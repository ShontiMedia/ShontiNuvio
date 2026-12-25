@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.extractor.ExtractorInput
import com.nuvio.tv.ui.screens.player.audiosync.PlaybackAudioTap
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Shonti live TV AI subtitles under mpv: mpv hands no audio to the app, so while the subtitles run a second, silent,
 * audio-only ExoPlayer plays the same channel and its decoded sound is read (never heard: volume 0, no audio focus,
 * PCM only, video and text off). Only for HLS/DASH channels, where a second reader is just more segment downloads;
 * a plain single stream (an IPTV .ts link) can allow one connection only, so the copy would cut the picture off.
 *
 * All calls on the main thread except [probe].
 */
internal class ShontiLiveSubsShadow(
    private val context: Context,
    val url: String,
    private val headers: Map<String, String>,
) {
    enum class Kind { Hls, Dash, SingleStream, Unknown }

    private var player: ExoPlayer? = null
    /** The newest clock conversion of the HLS copy (its time = the broadcast's own time + offset). */
    @Volatile private var clock: TimestampAdjuster? = null
    @Volatile var failed = false
        private set

    fun start(kind: Kind, resolvedUrl: String) {
        if (player != null) return
        val mime = when (kind) {
            Kind.Hls -> MimeTypes.APPLICATION_M3U8
            Kind.Dash -> MimeTypes.APPLICATION_MPD
            else -> return
        }
        failed = false
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = PlaybackAudioTap(
                // PCM only: the copy must always be decoded, whatever the HDMI output can take.
                DefaultAudioSink.Builder()
                    .setAudioCapabilities(AudioOutputRouteDetector.bluetoothPcmOnlyCapabilities())
                    .build(),
                ShontiLiveSubs,
            )
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON) // FFmpeg for AC3/E-AC3
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .apply {
                headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.let { setUserAgent(it.value) }
                setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) })
            }
        val item = MediaItem.Builder().setUri(Uri.parse(resolvedUrl)).setMimeType(mime).build()
        val source = if (kind == Kind.Hls) {
            HlsMediaSource.Factory(http)
                .setExtractorFactory(clockReadingExtractors())
                .setAllowChunklessPreparation(true)
                .createMediaSource(item)
        } else {
            DashMediaSource.Factory(http).createMediaSource(item)
        }
        val built = ExoPlayer.Builder(context, renderers).build()
        built.volume = 0f
        built.trackSelectionParameters = built.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_IMAGE, true)
            .build()
        built.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "silent copy failed: ${error.errorCodeName} ${error.message}")
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    built.seekToDefaultPosition()
                    built.prepare()
                    return
                }
                failed = true
            }
        })
        built.setMediaSource(source)
        built.prepare()
        built.playWhenReady = true
        player = built
        Log.i(TAG, "silent audio copy started ($kind)")
    }

    /** Hands every extractor on unchanged and only keeps its clock, for [broadcastClockMs]. */
    private fun clockReadingExtractors(): HlsExtractorFactory = object : HlsExtractorFactory by HlsExtractorFactory.DEFAULT {
        override fun createExtractor(
            uri: Uri,
            format: Format,
            muxedCaptionFormats: List<Format>?,
            timestampAdjuster: TimestampAdjuster,
            responseHeaders: Map<String, List<String>>,
            sniffingExtractorInput: ExtractorInput,
            playerId: PlayerId,
        ): HlsMediaChunkExtractor {
            clock = timestampAdjuster
            return HlsExtractorFactory.DEFAULT.createExtractor(
                uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId,
            )
        }
    }

    /** Where the copy is now on the broadcast's own clock (the timestamps in the stream), or null when not known. */
    fun broadcastClockMs(): Long? {
        val playing = player?.takeIf { it.isPlaying } ?: return null
        val offsetUs = clock?.timestampOffsetUs?.takeIf { it != C.TIME_UNSET } ?: return null
        val timeline = playing.currentTimeline
        if (timeline.isEmpty) return null
        val window = timeline.getWindow(playing.currentMediaItemIndex, Timeline.Window())
        return window.positionInFirstPeriodMs + playing.currentPosition - offsetUs / 1_000L
    }

    fun release() {
        player?.let { runCatching { it.release() } }
        player = null
    }

    companion object {
        private const val TAG = "ShontiLiveSubsShadow"

        private val probeHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        private val SINGLE_STREAM_EXTENSIONS = listOf(".ts", ".m2ts", ".mp4", ".mkv", ".flv", ".aac", ".mp3")

        fun isSingleStreamUrl(url: String): Boolean {
            val path = Uri.parse(url).path.orEmpty().lowercase(Locale.US)
            return SINGLE_STREAM_EXTENSIONS.any { path.endsWith(it) }
        }

        /** What [url] is, from its name or else its first bytes, and the url after redirects. Call off the main thread. */
        fun probe(url: String, headers: Map<String, String>): Pair<Kind, String> {
            when (PlayerMediaSourceFactory.inferMimeType(url, null)) {
                MimeTypes.APPLICATION_M3U8 -> return Kind.Hls to url
                MimeTypes.APPLICATION_MPD -> return Kind.Dash to url
            }
            // Don't even open a plain stream for a look: a one-connection IPTV account could drop the picture.
            if (isSingleStreamUrl(url)) return Kind.SingleStream to url
            return runCatching {
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }.build()
                probeHttp.newCall(request).execute().use { response ->
                    val finalUrl = response.request.url.toString()
                    val type = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                    val head = response.body?.source()?.let { src ->
                        src.request(64)
                        src.buffer.snapshot(minOf(64L, src.buffer.size).toInt()).utf8()
                    }.orEmpty().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
                    when {
                        head.startsWith("#EXTM3U") || "mpegurl" in type -> Kind.Hls to finalUrl
                        head.startsWith("<?xml") && "<MPD" in head || "dash+xml" in type -> Kind.Dash to finalUrl
                        PlayerMediaSourceFactory.inferMimeType(finalUrl, null) == MimeTypes.APPLICATION_M3U8 -> Kind.Hls to finalUrl
                        PlayerMediaSourceFactory.inferMimeType(finalUrl, null) == MimeTypes.APPLICATION_MPD -> Kind.Dash to finalUrl
                        else -> Kind.SingleStream to finalUrl
                    }
                }
            }.getOrElse { Kind.Unknown to url }
        }
    }
}
