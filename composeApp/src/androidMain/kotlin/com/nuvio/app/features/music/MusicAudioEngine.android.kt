package com.nuvio.app.features.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Android music sound: one ExoPlayer inside a media3 session. [ShontiMusicService] carries the session, so the
 * system shows the music notification and lock-screen controls and the song keeps playing with the app in the
 * background. The queue lives in [MusicPlayer]; the session's player only ever holds the current song, and its
 * next / previous buttons are forwarded to the queue.
 */
actual object MusicAudioEngine {
    private const val TAG = "MusicAudioEngine"
    private var appContext: Context? = null
    private var listener: MusicEngineListener? = null
    private var exo: ExoPlayer? = null
    private var offlinePolicy: MusicOfflinePolicy? = null
    internal var session: MediaSession? = null
        private set

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    private fun player(): ExoPlayer? {
        exo?.let { return it }
        val context = appContext ?: return null
        val offline = MusicOfflinePolicy.of(context).also { offlinePolicy = it }
        val p = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setLoadErrorHandlingPolicy(offline))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) listener?.onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                listener?.onError(error.errorCodeName)
            }
        })
        // The notification's next / previous go to our queue (the player itself holds one song).
        val forwarding = object : ForwardingPlayer(p) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

            // A Play key with no song loaded (no source found, or nothing queued) must not reach the player:
            // media3 would start the service in the foreground with nothing to show and Android kills the app
            // ("startForegroundService() did not then call startForeground()"). The queue decides.
            override fun play() {
                if (p.mediaItemCount == 0 || p.playbackState == Player.STATE_IDLE) listener?.onRemotePlayPause() else super.play()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady && (p.mediaItemCount == 0 || p.playbackState == Player.STATE_IDLE)) listener?.onRemotePlayPause()
                else super.setPlayWhenReady(playWhenReady)
            }
            override fun seekToNext() { listener?.onRemoteNext() }
            override fun seekToNextMediaItem() { listener?.onRemoteNext() }
            override fun seekToPrevious() { listener?.onRemotePrevious() }
            override fun seekToPreviousMediaItem() { listener?.onRemotePrevious() }
            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true
        }
        session = MediaSession.Builder(context, forwarding).setId("shonti_music").build()
        exo = p
        return p
    }

    actual fun play(url: String, info: MusicNowPlaying, startMs: Long, paused: Boolean) {
        val context = appContext ?: return
        val p = player() ?: return
        val metadata = MediaMetadata.Builder()
            .setTitle(info.title)
            .setArtist(info.artist)
            .setAlbumTitle(info.album)
            .setArtworkUri(info.artworkUrl?.let(Uri::parse))
            .setIsPlayable(true)
            .build()
        p.setMediaItem(MediaItem.Builder().setUri(url).setMediaMetadata(metadata).build(), startMs.coerceAtLeast(0))
        p.prepare()
        p.playWhenReady = !paused
        // The service shows the notification and keeps the process alive while music plays (media3 moves it to
        // the foreground itself once the song plays). The user just tapped play, so the app is in front.
        runCatching { context.startService(Intent(context, ShontiMusicService::class.java)) }
            .onFailure { Log.w(TAG, "music service not started", it) }
    }

    actual fun pause() { exo?.pause() }
    actual fun resume() { exo?.play() }
    actual fun seekTo(positionMs: Long) { exo?.seekTo(positionMs.coerceAtLeast(0)) }

    actual fun stop() {
        exo?.stop()
        exo?.clearMediaItems()
        appContext?.let { runCatching { it.stopService(Intent(it, ShontiMusicService::class.java)) } }
    }

    actual fun isPlaying(): Boolean = exo?.isPlaying == true
    actual fun wantsToPlay(): Boolean = exo?.playWhenReady == true
    actual fun waitsForNetwork(): Boolean = exo?.playbackState == Player.STATE_BUFFERING && offlinePolicy?.isWaiting() == true
    actual fun positionMs(): Long = exo?.currentPosition ?: 0
    actual fun durationMs(): Long = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0

    actual fun setListener(listener: MusicEngineListener) {
        this.listener = listener
    }
}

/** Holds the music session: media3 turns it into the notification + lock-screen controls (foreground while playing). */
class ShontiMusicService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        MusicAudioEngine.session?.let { addSession(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = MusicAudioEngine.session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // swiping the app away while paused ends the music; while playing it keeps going (like other players)
        val session = MusicAudioEngine.session
        if (session == null || !session.player.playWhenReady) stopSelf()
    }
}
