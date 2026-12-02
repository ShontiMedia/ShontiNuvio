package com.nuvio.app.features.telegram.live

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * ShontiNuvio: plays one channel's Telegram live broadcast. Joins the broadcast (muted, as a viewer, through the
 * viewer's own Telegram account), reads it one second at a time and keeps the last seconds as HLS segments for
 * the player. Telegram streams a channel's "live stream" (RTMP) as files, so no call engine is needed; an ordinary
 * voice/video chat needs WebRTC and is reported as unsupported. Ends itself when nothing asked for it for a while.
 * Follows StreamGram's live-tv branch (GPL-3.0): same timing, buffer sizes and recovery.
 */
class TelegramLiveSession(val chatId: Long, private val scope: CoroutineScope) {
    class Segment(val sequence: Long, val epoch: Int, val media: ByteArray)

    val id: String = hex(9)

    private val lock = Mutex()
    private val segments = ArrayList<Segment>()
    private val retired = ArrayList<Pair<Segment, Long>>()
    private val inits = HashMap<Int, ByteArray>()
    private val ready = CompletableDeferred<Unit>()
    var touchedAt = TelegramLive.now()
        private set
    var ended = false
        private set
    var failure: String? = null
        private set
    private var job: Job? = null

    fun start() {
        job = scope.launch { run() }
    }

    fun touch() {
        touchedAt = TelegramLive.now()
    }

    fun stop() {
        ended = true
        job?.cancel()
        if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException(failure ?: "stopped"))
    }

    /** Waits until enough seconds are buffered; false when the broadcast cannot be played. */
    suspend fun awaitReady(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { runCatching { ready.await() }.isSuccess } ?: false

    suspend fun playlist(): String? {
        touch()
        val current = lock.withLock { pruneLocked(); segments.toList() }
        if (current.isEmpty()) return null
        val lines = arrayListOf(
            "#EXTM3U", "#EXT-X-VERSION:7", "#EXT-X-TARGETDURATION:1",
            "#EXT-X-START:TIME-OFFSET=-$STARTUP_SEGMENTS.000,PRECISE=NO",
            "#EXT-X-MEDIA-SEQUENCE:${current.first().sequence}",
            "#EXT-X-DISCONTINUITY-SEQUENCE:${current.first().epoch}",
        )
        var epoch: Int? = null
        for (segment in current) {
            if (epoch != segment.epoch) {
                if (epoch != null) lines += "#EXT-X-DISCONTINUITY"
                lines += "#EXT-X-MAP:URI=\"$id/init-${segment.epoch}.mp4\""
                epoch = segment.epoch
            }
            lines += "#EXTINF:1.000,"
            lines += "$id/segment-${segment.sequence}.m4s"
        }
        return lines.joinToString("\n", postfix = "\n")
    }

    suspend fun asset(name: String): ByteArray? {
        touch()
        lock.withLock {
            pruneLocked()
            INIT.matchEntire(name)?.let { return inits[it.groupValues[1].toInt()] }
            SEGMENT.matchEntire(name)?.let { match ->
                val sequence = match.groupValues[1].toLong()
                return segments.firstOrNull { it.sequence == sequence }?.media
                    ?: retired.firstOrNull { it.first.sequence == sequence }?.first?.media
            }
        }
        return null
    }

    private fun pruneLocked() {
        val now = TelegramLive.now()
        retired.removeAll { it.second <= now }
        val epochs = segments.mapTo(HashSet()) { it.epoch } + retired.map { it.first.epoch }
        inits.keys.retainAll(epochs)
    }

    private suspend fun publish(segment: Segment, init: ByteArray) {
        lock.withLock {
            inits[segment.epoch] = init
            segments += segment
            var bytes = segments.sumOf { it.media.size }
            while (segments.size > PLAYLIST_SEGMENTS || bytes > MAX_PLAYLIST_BYTES) {
                val old = segments.removeAt(0)
                bytes -= old.media.size
                // Kept a little longer: a player may still fetch it from the previous playlist (RFC 8216 6.2.2).
                retired += old to TelegramLive.now() + RETIRED_SEGMENT_MS
            }
            pruneLocked()
            if (segments.size >= STARTUP_SEGMENTS && !ready.isCompleted) ready.complete(Unit)
        }
    }

    private suspend fun bufferedTooMuch(): Boolean = lock.withLock {
        segments.size + retired.size >= MAX_BUFFERED_SEGMENTS
    }

    private suspend fun run() {
        var groupCallId = 0
        var joined = false
        try {
            val call = TelegramLive.broadcast(chatId)
            if (call == null || call.state != TelegramLive.State.Live) {
                failure = call?.state?.name ?: "Offline"
                throw IllegalStateException("Broadcast not live: $failure")
            }
            groupCallId = call.groupCallId

            suspend fun join() {
                val ssrc = Random.nextInt(0x7ffffffe) + 1
                val payload = """{"ssrc":$ssrc,"ufrag":"${hex(8)}","pwd":"${hex(16)}","fingerprints":[]}"""
                val text = TelegramLivePlatform.join(groupCallId, ssrc, payload, JOIN_TIMEOUT_MS)
                joined = true
                if (text.isNotBlank() && !text.contains("\"stream\"") && !text.contains("\"rtmp\"")) {
                    log.w { "Live broadcast of $chatId answered without a stream: ${text.take(120)}" }
                }
            }
            join()

            var timeMs = 0L
            var nextChunkAt = 0L
            var sequence = 0L
            var epoch = 0
            var signature = ""
            var needsKeyframe = true
            var lastProgress = TelegramLive.now()
            var resyncs = 0
            while (scope.isActive && !ended) {
                if (TelegramLive.now() - touchedAt > IDLE_STOP_MS) {
                    log.d { "Live broadcast of $chatId: nobody watching, leaving" }
                    break
                }
                if (bufferedTooMuch()) {
                    delay(100)
                    lastProgress = TelegramLive.now()
                    continue
                }
                try {
                    if (TelegramLive.now() - lastProgress > STALL_MS) throw IllegalStateException("Live publisher stalled")
                    if (timeMs == 0L) {
                        val offset = TelegramLivePlatform.streamTimeOffset(groupCallId, REQUEST_TIMEOUT_MS)
                        timeMs = offset?.let { (it / 1000) * 1000 - SOURCE_BUFFER_MS } ?: 0L
                        if (timeMs <= 0L) {
                            timeMs = 0L
                            delay(1000)
                            continue
                        }
                        // The source's own clock against ours, not the device's absolute time.
                        nextChunkAt = TelegramLive.now() - SOURCE_BUFFER_MS + 1000 + CHUNK_PUBLISH_MARGIN_MS
                    }
                    val wait = nextChunkAt - TelegramLive.now()
                    if (wait > 0) delay(wait)
                    val data = TelegramLivePlatform.streamSegment(groupCallId, timeMs, REQUEST_TIMEOUT_MS)
                    val part = TelegramLiveRemuxer.remux(data, sequence)
                    if (signature.isNotEmpty() && part.signature != signature) {
                        epoch++
                        needsKeyframe = true
                    }
                    signature = part.signature
                    timeMs += 1000
                    nextChunkAt += 1000
                    if (needsKeyframe && !part.startsWithKeyframe) continue
                    needsKeyframe = false
                    publish(Segment(sequence, epoch, part.media), part.init)
                    sequence++
                    lastProgress = TelegramLive.now()
                    resyncs = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UnsupportedLiveMediaException) {
                    failure = "Unsupported"
                    throw e
                } catch (e: Exception) {
                    val code = (e as? TgLiveException)?.code.orEmpty()
                    if (code.contains("TIME_TOO_BIG") || code.startsWith("FLOOD_WAIT") || code.contains("Too Many Requests")) {
                        // Not published yet: try the same second again shortly.
                        nextChunkAt = TelegramLive.now() + NOT_READY_RETRY_MS
                        continue
                    }
                    log.w { "Live broadcast of $chatId resynchronizing (${resyncs + 1}): ${e.message}" }
                    if (++resyncs > 3) throw IllegalStateException("Live resynchronization failed")
                    val rejoin = code.contains("GROUPCALL_JOIN_MISSING") || code.contains("GROUPCALL_FORBIDDEN") ||
                        code.contains("not joined", ignoreCase = true)
                    if (rejoin) {
                        join()
                        lastProgress = TelegramLive.now()
                        continue
                    }
                    if (code.isNotEmpty() && code != "TIMEOUT") {
                        val current = TelegramLive.broadcast(chatId)
                        if (current == null || current.state != TelegramLive.State.Live || current.groupCallId != groupCallId) {
                            failure = current?.state?.name ?: "Offline"
                            throw IllegalStateException("Broadcast changed")
                        }
                    }
                    timeMs = 0L
                    epoch++
                    needsKeyframe = true
                    lastProgress = TelegramLive.now()
                    delay(1000)
                }
            }
        } catch (e: CancellationException) {
            // Stopped.
        } catch (e: Exception) {
            if (failure == null) failure = e.message ?: "Unavailable"
            log.w { "Live broadcast of $chatId stopped: ${e.message}" }
        } finally {
            ended = true
            if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException(failure ?: "ended"))
            if (joined && groupCallId != 0) {
                withContext(NonCancellable) { runCatching { TelegramLivePlatform.leave(groupCallId) } }
            }
            TelegramLive.sessionEnded(this)
        }
    }

    companion object {
        private val log = Logger.withTag("TelegramLive")
        const val PLAYLIST_SEGMENTS = 12
        const val STARTUP_SEGMENTS = 4
        private const val SOURCE_BUFFER_MS = 8_000L
        private const val CHUNK_PUBLISH_MARGIN_MS = 250L
        private const val NOT_READY_RETRY_MS = 500L
        private const val RETIRED_SEGMENT_MS = (PLAYLIST_SEGMENTS + 1) * 1000L
        private const val MAX_BUFFERED_SEGMENTS = 48
        private const val MAX_PLAYLIST_BYTES = 12 * 1024 * 1024
        private const val STALL_MS = 15_000L
        private const val IDLE_STOP_MS = 30_000L
        private const val REQUEST_TIMEOUT_MS = 10_000L
        private const val JOIN_TIMEOUT_MS = 15_000L
        private val INIT = Regex("""init-(\d+)\.mp4""")
        private val SEGMENT = Regex("""segment-(\d+)\.m4s""")

        private fun hex(bytes: Int) = Random.nextBytes(bytes).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}
