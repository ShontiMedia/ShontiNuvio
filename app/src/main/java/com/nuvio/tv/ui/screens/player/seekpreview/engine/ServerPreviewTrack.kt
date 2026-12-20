package com.nuvio.tv.ui.screens.player.seekpreview.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.nuvio.tv.ui.screens.player.seekpreview.SeekPreviewThumbnail
import com.nuvio.tv.ui.screens.player.seekpreview.SeekPreviewTrack
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Exact server-owned images stay independent of video generation and use bounded tile decoding. */
internal class ServerPreviewTrack private constructor(
    context: Context, identity: String, url: String, private val durationMs: Long,
    private val provider: PreviewPictureProvider, private val onUnavailable: () -> Unit,
    /** Pictures this far apart are also made ahead of any scrub, and stand in for their surroundings; 0 makes none. */
    private val fillSpacingMs: Long = 0L,
) : SeekPreviewTrack {
    private data class Request(val position: Long, val generation: Long, val at: Long)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong()
    private val images = PreviewLru<PreviewImageKey, Bitmap>(4 * 1024 * 1024) { it.allocationByteCount }
    private val resources = PreviewResources(context) { images.clear(); provider.cancel() }
    private val health = PreviewPlaybackHealth()
    private val store = PreviewStore(File(context.applicationContext.cacheDir, "seek_preview_engine_v1"),
        "$identity|server|${PreviewStore.digest(url.toByteArray())}", resources.budget.diskBytes, slotMs = 1)
    @Volatile private var request: Request? = null
    @Volatile private var playing = true
    @Volatile private var stalled = false
    @Volatile private var ahead = 0L
    @Volatile private var playhead = 0L
    override val revision = MutableStateFlow(0)
    override var offsetMs = 0L
    override val isLocal = true
    init { scope.launch { work() } }
    fun updatePlayback(playing: Boolean, stalled: Boolean, positionMs: Long, bufferedMs: Long, droppedFrames: Int) {
        this.playing = playing; this.stalled = stalled; playhead = positionMs; ahead = (bufferedMs - positionMs).coerceAtLeast(0)
        health.observe(SystemClock.elapsedRealtime(), playing, stalled, droppedFrames)
        if (stalled) provider.cancel()
    }
    override suspend fun thumbnailFor(positionMs: Long): SeekPreviewThumbnail? {
        if (closed.get()) return null
        if (request?.position != positionMs) {
            request = Request(positionMs, generation.incrementAndGet(), SystemClock.elapsedRealtime())
            provider.cancel()
        }
        return lookup(positionMs)
    }
    override suspend fun sideThumbnailFor(positionMs: Long) = lookup(positionMs)
    override fun externalPreviewAvailable(positionMs: Long) { request = null; generation.incrementAndGet(); provider.cancel() }
    private suspend fun lookup(positionMs: Long): SeekPreviewThumbnail? {
        if (closed.get()) return null
        val entry = store.nearest(positionMs, 0) ?: return standIn(positionMs)
        val key = store.imageKey(entry)
        val bitmap = images[key] ?: withContext(Dispatchers.IO) {
            if (!resources.allowsImages()) return@withContext null
            val bytes = store.read(entry) ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..640 || bounds.outHeight !in 1..640) return@withContext null
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })?.also { images.put(key, it) }
            } catch (_: OutOfMemoryError) { images.clear(); null }
        } ?: return null
        return SeekPreviewThumbnail(bitmap, entry.timeMs, minOf(durationMs, entry.endMs), origin = "SERVER", actualFrameMs = entry.timeMs)
    }
    /** A nearby picture at low resolution, so it reads as blurred, until the real one is ready. */
    private suspend fun standIn(positionMs: Long): SeekPreviewThumbnail? {
        if (fillSpacingMs <= 0) return null
        val entry = store.nearest(positionMs, fillSpacingMs) ?: return null
        val bitmap = withContext(Dispatchers.IO) {
            if (!resources.allowsImages()) return@withContext null
            val bytes = store.read(entry) ?: return@withContext null
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 }) }.getOrNull()
        } ?: return null
        val start = positionMs / STAND_IN_SLOT_MS * STAND_IN_SLOT_MS
        return SeekPreviewThumbnail(bitmap, start, minOf(durationMs, start + STAND_IN_SLOT_MS).coerceAtLeast(start + 1),
            approximate = true, origin = "SERVER", actualFrameMs = entry.timeMs)
    }
    /** The next picture to make while nobody scrubs, nearest the playing position first. */
    private fun nextFill(tried: Set<Long>): Long? {
        if (fillSpacingMs <= 0 || playing && ahead < FILL_BUFFER_MS) return null
        return (0 until durationMs step fillSpacingMs).filter { it !in tried && store.nearest(it, 0) == null }
            .minByOrNull { kotlin.math.abs(it - playhead) }
    }
    private suspend fun work() {
        var failures = 0
        val filled = hashSetOf<Long>()
        var observedGeneration = -1L
        val attempted = hashSetOf<Long>()
        try {
            while (!closed.get()) {
                val target = request
                if (target == null && fillSpacingMs <= 0 || target != null && SystemClock.elapsedRealtime() - target.at < 150 || resources.hidden || stalled ||
                    !resources.allowsImages() || !health.allows(SystemClock.elapsedRealtime(), playing) || playing && ahead < 10_000) {
                    delay(100); continue
                }
                val current = generation.get()
                if (observedGeneration != current) { attempted.clear(); observedGeneration = current }
                val around = target?.let {
                    val center = store.nearest(it.position, 0)
                    val interval = center?.let { found -> found.endMs - found.timeMs } ?: 10_000
                    intArrayOf(0, 1, -1, 2, -2).map { step -> it.position + step * interval }
                        .firstOrNull { at -> at in 0 until durationMs && at !in attempted && store.nearest(at, 0) == null }
                }
                val wanted = around ?: nextFill(filled)
                if (wanted == null) { delay(250); continue }
                if (around == null) { filled += wanted; delay(FILL_PAUSE_MS); if (generation.get() != current) { filled -= wanted; continue } }
                try {
                    val picture = provider.picture(wanted)
                    if (generation.get() != current && around != null) { picture?.bitmap?.recycle(); continue }
                    attempted += wanted
                    if (picture == null) {
                        if (fillSpacingMs <= 0 && wanted == target?.position) { onUnavailable(); break }
                        continue
                    }
                    try {
                        if (!closed.get() && (around == null || generation.get() == current)) {
                            val bytes = ByteArrayOutputStream().also { picture.bitmap.compress(Bitmap.CompressFormat.WEBP, 80, it) }.toByteArray()
                            store.put(picture.timeMs, picture.timeMs, PreviewOrigin.SERVER, bytes, endMs = picture.endMs)
                            revision.value++
                        }
                    } finally { picture.bitmap.recycle() }
                    failures = 0
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: OutOfMemoryError) { images.clear(); onUnavailable(); break }
                catch (_: Exception) {
                    if (generation.get() != current || resources.hidden || stalled) { filled -= wanted; continue }
                    if (++failures >= 3) {
                        if (fillSpacingMs <= 0) { onUnavailable(); break }
                        failures = 3 // One segment that keeps failing must not end previews for the rest.
                        attempted += wanted
                    }
                    delay((1000L shl failures).coerceAtMost(30_000))
                }
            }
        } finally { provider.close() }
    }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        provider.close(); resources.close(); scope.cancel(); images.clear()
        CoroutineScope(Dispatchers.IO).launch { store.close() }
    }
    companion object {
        private const val STAND_IN_SLOT_MS = 10_000L
        private const val FILL_BUFFER_MS = 20_000L
        private const val FILL_PAUSE_MS = 1_000L
        /** An HLS stream has no file to index, so its pictures come from its own segments. */
        fun openHls(context: Context, identity: String, durationMs: Long, url: String, headers: Map<String, String>): ServerPreviewTrack =
            ServerPreviewTrack(context, identity, url, durationMs, HlsPreviewProvider(context.applicationContext, url, headers),
                onUnavailable = {}, fillSpacingMs = maxOf(60_000L, durationMs / 60))
        fun open(context: Context, identity: String, durationMs: Long, url: String, headers: Map<String, String>, sourceId: String?,
                 onUnavailable: () -> Unit): ServerPreviewTrack? = ServerPreviewProvider.forStream(url, headers, sourceId)?.let {
            ServerPreviewTrack(context, identity, url, durationMs, it, onUnavailable)
        }
    }
}
