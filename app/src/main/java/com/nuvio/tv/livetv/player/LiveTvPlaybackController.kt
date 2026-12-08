package com.nuvio.tv.livetv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.nuvio.tv.livetv.model.LiveChannel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** What the Sports page's video window shows (same shape as NuvioTVLauncher's Live TV player state). */
data class LivePlaybackState(
    val channelKey: String? = null,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val error: String? = null,
    val reconnectAttempt: Int = 0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val pixelRatio: Float = 1f,
    val catchupTitle: String? = null,
    val userPaused: Boolean = false,
    val hasRenderedVideoFrame: Boolean = false
)

/**
 * ShontiNuvio Sports port: the one ExoPlayer behind the Sports page's video window (game channels, replays and
 * highlights). NuvioTVLauncher shares this player with its whole Live TV; ShontiNuvio's Live TV has its own player,
 * so here it is a small player of its own with the same calls the ported page makes. Created on first use and
 * released when the page lets go of it.
 */
@OptIn(UnstableApi::class)
@Singleton
class LiveTvPlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _state = MutableStateFlow(LivePlaybackState())
    val state: StateFlow<LivePlaybackState> = _state.asStateFlow()

    private var exo: ExoPlayer? = null
    private var currentChannel: LiveChannel? = null
    private var attached = 0

    /** The channel the player is on (as it was when playback started). */
    val playingChannel: LiveChannel? get() = currentChannel

    /** A live channel (not a replay or highlight) is playing: what channel checks may measure. */
    internal val sportsProbeChannel: LiveChannel?
        get() = currentChannel?.takeIf {
            _state.value.catchupTitle == null && it.sourceId != com.nuvio.tv.livetv.sports.SportsVideos.SOURCE_ID
        }

    /** Frames per second measured on the playing stream (not measured here). */
    val measuredFps: Float get() = 0f

    /** Sports: the next channel for the game when this one fails (kept for the ported page; not used here). */
    var gameFailover: ((failedKey: String, canTry: (LiveChannel) -> Boolean) -> LiveChannel?)? = null
    internal var onBackupSwitched: ((LiveChannel) -> Unit)? = null

    val player: Player? get() = exo

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(error = error.errorCodeName, isPlaying = false, isBuffering = false) }
        }

        override fun onRenderedFirstFrame() {
            _state.update { it.copy(hasRenderedVideoFrame = true) }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            _state.update {
                it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height, pixelRatio = videoSize.pixelWidthHeightRatio)
            }
        }
    }

    private fun ensurePlayer(): ExoPlayer = exo ?: ExoPlayer.Builder(context).build().also {
        it.addListener(listener)
        exo = it
    }

    /** The window takes the player (made on first use). */
    fun attach(): ExoPlayer {
        attached++
        return ensurePlayer()
    }

    /** The window lets go; with nobody left and nothing playing, the player is released. */
    fun detach() {
        attached = (attached - 1).coerceAtLeast(0)
        if (attached == 0 && currentChannel == null) release()
    }

    /**
     * ShontiNuvio: "watch full screen" opens the channel in the app's own player (as Live TV does), not in this
     * small one. The page asks first ([requestFullscreen]); the next live channel it starts goes to [onFullscreen].
     */
    var onFullscreen: ((LiveChannel) -> Unit)? = null
    @Volatile private var fullscreenAskedAt = 0L

    fun requestFullscreen() { fullscreenAskedAt = android.os.SystemClock.elapsedRealtime() }

    /** A full-screen request still waiting (taken once). */
    fun takeFullscreenRequest(): Boolean {
        val asked = fullscreenAskedAt
        fullscreenAskedAt = 0L
        return asked != 0L && android.os.SystemClock.elapsedRealtime() - asked < FULLSCREEN_WAIT_MS
    }

    /** The Sports page is checking a channel before it plays it ([play] comes next, or the check is dropped). */
    @Volatile var playPending = false

    fun play(channel: LiveChannel, catchupTitle: String? = null) {
        playPending = false
        val handler = onFullscreen
        if (catchupTitle == null && handler != null && takeFullscreenRequest()) {
            stop()
            handler(channel)
            return
        }
        val p = ensurePlayer()
        currentChannel = channel
        _state.value = LivePlaybackState(channelKey = channel.key, isBuffering = true, catchupTitle = catchupTitle)
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(channel.headers)
            .apply { channel.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { setUserAgent(it.value) } }
        val source = DefaultMediaSourceFactory(context).setDataSourceFactory(http)
            .createMediaSource(MediaItem.fromUri(channel.url))
        p.setMediaSource(source)
        p.prepare()
        p.playWhenReady = true
    }

    fun togglePause() {
        val p = exo ?: return
        val pause = p.playWhenReady
        p.playWhenReady = !pause
        _state.update { it.copy(userPaused = pause) }
    }

    fun stop() {
        currentChannel = null
        exo?.stop()
        exo?.clearMediaItems()
        _state.value = LivePlaybackState()
        if (attached == 0) release()
    }

    fun onSurfaceAttached() = Unit

    /** The page has no room for the window: keep the sound, stop drawing. */
    fun setPictureHidden(hidden: Boolean) = Unit

    private fun release() {
        exo?.removeListener(listener)
        exo?.release()
        exo = null
    }

    private companion object {
        const val FULLSCREEN_WAIT_MS = 6_000L
    }
}
