package com.nuvio.tv.shonti.device

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ShontiNuvio "run format test" (idea from ARVIO): plays a one-second clip of each format on an
 * off-screen surface and records whether video frames and audio really came out. The result is saved per
 * device and corrects [ShontiDeviceCaps] (a decoder that is listed but fails counts as missing), so the
 * smart filter follows what this device actually did.
 *
 * Clips live in assets/shonti-format-check (320x180, made with ffmpeg; about 0.6 MB together).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object ShontiFormatTest {

    enum class Outcome { PASSED, FAILED }

    data class Result(val outcome: Outcome, val decoder: String? = null, val hardware: Boolean? = null)

    /** key -> asset file; keys match [ShontiDeviceCaps] fields. */
    val CLIPS: List<Pair<String, String>> = listOf(
        "avc" to "avc.mp4",
        "aac" to "avc.mp4",
        "hevc" to "hevc.mp4",
        "hevc10" to "hevc10.mp4",
        "av1" to "av1.mp4",
        "ac3" to "ac3.mkv",
        "eac3" to "eac3.mkv",
        "dts" to "dts.mkv",
        "truehd" to "truehd.mkv",
    )

    private const val PREFS = "shonti_format_test"
    private const val CLIP_TIMEOUT_MS = 5_000L

    fun savedResults(context: Context): Map<String, Outcome> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CLIPS.mapNotNull { (key, _) ->
            prefs.getString(key, null)?.let { v -> runCatching { key to Outcome.valueOf(v) }.getOrNull() }
        }.toMap()
    }

    fun hasResults(context: Context): Boolean = savedResults(context).isNotEmpty()

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    internal fun correct(base: ShontiDeviceCaps.VideoCodec, test: Outcome?): ShontiDeviceCaps.VideoCodec = when {
        test == Outcome.FAILED -> ShontiDeviceCaps.VideoCodec(ShontiDeviceCaps.Level.NONE)
        test == Outcome.PASSED && base.level == ShontiDeviceCaps.Level.NONE ->
            base.copy(level = ShontiDeviceCaps.Level.SOFTWARE, maxWidth = 1920, maxHeight = 1080)
        else -> base
    }

    internal fun correct(base: ShontiDeviceCaps.Audio, test: Outcome?): ShontiDeviceCaps.Audio = when {
        test == Outcome.FAILED && base != ShontiDeviceCaps.Audio.PASSTHROUGH -> ShontiDeviceCaps.Audio.NONE
        test == Outcome.PASSED && base == ShontiDeviceCaps.Audio.NONE -> ShontiDeviceCaps.Audio.DECODED
        else -> base
    }

    /** Plays every clip, saves the results and refreshes [ShontiDeviceCaps]. [onProgress] gets (done, total). */
    suspend fun runAll(context: Context, onProgress: (Int, Int) -> Unit = { _, _ -> }): Map<String, Result> {
        val app = context.applicationContext
        val files = CLIPS.map { it.second }.distinct()
        val byFile = linkedMapOf<String, Result>()
        files.forEachIndexed { i, file ->
            onProgress(i, files.size)
            byFile[file] = play(app, file, needsAudio = file !in VIDEO_ONLY)
        }
        onProgress(files.size, files.size)
        val results = CLIPS.associate { (key, file) -> key to byFile.getValue(file) }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        results.forEach { (key, r) -> prefs.putString(key, r.outcome.name) }
        prefs.apply()
        ShontiDeviceCaps.refresh(app)
        return results
    }

    private val VIDEO_ONLY = setOf("hevc.mp4", "hevc10.mp4", "av1.mp4")

    private suspend fun play(context: Context, file: String, needsAudio: Boolean): Result =
        withContext(Dispatchers.Main.immediate) {
            val done = CompletableDeferred<Result>()
            val texture = if (Build.VERSION.SDK_INT >= 26) SurfaceTexture(false) else SurfaceTexture(0)
            val surface = Surface(texture)
            var player: ExoPlayer? = null
            try {
                texture.setDefaultBufferSize(320, 180)
                val renderers = DefaultRenderersFactory(context)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                    .setEnableDecoderFallback(true)
                val exo = ExoPlayer.Builder(context, renderers).build()
                player = exo
                exo.volume = 0f
                var video = false
                var audio = !needsAudio
                var decoder: String? = null
                var audioDecoder: String? = null
                fun finish() {
                    if (video && audio) {
                        val name = if (file.endsWith(".mkv")) audioDecoder ?: decoder else decoder
                        done.complete(Result(Outcome.PASSED, name, name?.let(::looksHardware)))
                    }
                }
                exo.addAnalyticsListener(object : AnalyticsListener {
                    override fun onVideoDecoderInitialized(
                        eventTime: AnalyticsListener.EventTime, decoderName: String,
                        initializedTimestampMs: Long, initializationDurationMs: Long,
                    ) { decoder = decoderName }

                    override fun onAudioDecoderInitialized(
                        eventTime: AnalyticsListener.EventTime, decoderName: String,
                        initializedTimestampMs: Long, initializationDurationMs: Long,
                    ) { audioDecoder = decoderName }

                    override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                        audio = true
                        finish()
                    }
                })
                exo.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        video = true
                        finish()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        done.complete(Result(Outcome.FAILED))
                    }

                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        // A track the renderers can't take at all = this format is unsupported.
                        tracks.groups.forEach { g ->
                            val type = g.type
                            if ((type == androidx.media3.common.C.TRACK_TYPE_VIDEO || (needsAudio && type == androidx.media3.common.C.TRACK_TYPE_AUDIO)) &&
                                !g.isSupported
                            ) {
                                done.complete(Result(Outcome.FAILED))
                            }
                        }
                    }
                })
                exo.setVideoSurface(surface)
                exo.setMediaItem(MediaItem.fromUri("asset:///shonti-format-check/$file"))
                exo.prepare()
                exo.play()
                withTimeoutOrNull(CLIP_TIMEOUT_MS) { done.await() } ?: Result(Outcome.FAILED)
            } catch (_: Exception) {
                Result(Outcome.FAILED)
            } finally {
                runCatching { player?.release() }
                surface.release()
                texture.release()
            }
        }

    private fun looksHardware(name: String): Boolean {
        val n = name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("c2.google.") ||
            n.contains("ffmpeg") || n.contains("libdav1d") || n.contains("dav1d") || n.contains(".sw"))
    }
}
