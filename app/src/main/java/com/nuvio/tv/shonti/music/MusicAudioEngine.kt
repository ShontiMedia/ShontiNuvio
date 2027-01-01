package com.nuvio.tv.shonti.music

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
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Android music sound: one ExoPlayer inside a media3 session. [ShontiMusicService] carries the session, so the
 * system shows the music notification and lock-screen controls and the song keeps playing with the app in the
 * background. The queue lives in [MusicPlayer]; the session's player holds the current song and, loading behind it,
 * the next one, which it never starts by itself. Its next / previous buttons are forwarded to the queue.
 */
object MusicAudioEngine {
    private const val TAG = "MusicAudioEngine"
    private var appContext: Context? = null
    private var listener: MusicEngineListener? = null
    private var exo: ExoPlayer? = null
    private var offlinePolicy: MusicOfflinePolicy? = null
    /** The link of the next song, loading behind the current one. */
    private var nextUrl: String? = null
    private const val TOO_LATE_MS = 5_000L
    /** Longer than nearly any song: the whole song is loaded ahead. Memory stays capped by the usual 13 MB. */
    private const val LOAD_AHEAD_MS = 30 * 60_000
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
            .setMediaSourceFactory(DefaultMediaSourceFactory(MusicPiecesDataSource.Factory(DefaultDataSource.Factory(context))).setLoadErrorHandlingPolicy(offline))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        LOAD_AHEAD_MS,
                        LOAD_AHEAD_MS,
                        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
                        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                    )
                    .build()
            )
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

            // With the next song loading behind it, the current one ends in a pause instead.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) listener?.onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                listener?.onError(error.errorCodeName)
            }
        })
        // The notification's next / previous go to our queue (the player itself never moves on).
        val forwarding = object : ForwardingPlayer(p) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

            // A Play key with no song loaded (no source found, or nothing queued yet) must not reach the
            // player: media3 would start the service in the foreground with nothing to show and Android kills
            // the app ("startForegroundService() did not then call startForeground()"). The queue decides.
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

    private fun mediaItem(url: String, info: MusicNowPlaying): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(info.title)
            .setArtist(info.artist)
            .setAlbumTitle(info.album)
            .setArtworkUri(info.artworkUrl?.let(Uri::parse))
            .setIsPlayable(true)
            .build()
        val item = MediaItem.Builder().setUri(url).setMediaMetadata(metadata)
        // an HLS answer (some YouTube clients give only that) has no .m3u8 in its address
        if (url.contains("m3u8") || url.contains("/hls_")) item.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
        return item.build()
    }

    /**
     * Starts loading [url], the song after this one; [play] with the same link then starts it at once. The player
     * stops at the end of the current song and [MusicPlayer] decides, so it never moves on by itself. False: too
     * late for this song.
     */
    fun prepareNext(url: String, info: MusicNowPlaying): Boolean {
        val p = exo ?: return false
        if (p.mediaItemCount != 1 || p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) return false
        // The sound of the last seconds is with the audio output already: changing what follows could be heard.
        if (durationMs() - positionMs() < TOO_LATE_MS) return false
        p.pauseAtEndOfMediaItems = true
        p.addMediaItem(mediaItem(url, info))
        nextUrl = url
        return true
    }

    fun clearNext() {
        nextUrl = null
        val p = exo ?: return
        while (p.mediaItemCount > p.currentMediaItemIndex + 1) p.removeMediaItem(p.mediaItemCount - 1)
        p.pauseAtEndOfMediaItems = false
    }

    /** The rest of the song is loaded: nothing more is needed from the network. */
    fun isLoadedToEnd(): Boolean = durationMs() > 0 && (exo?.bufferedPosition ?: 0) >= durationMs() - 1_000

    /** Plays [url] from [startMs]; [paused]: made ready there, but not started. */
    fun play(url: String, info: MusicNowPlaying, startMs: Long = 0, paused: Boolean = false) {
        val context = appContext ?: return
        val p = player() ?: return
        // Loaded already as the next song: go to it. An error (state IDLE) needs a fresh start.
        val loaded = nextUrl == url && startMs <= 0 && p.mediaItemCount == 2 && p.currentMediaItemIndex == 0 &&
            p.playbackState != Player.STATE_IDLE
        nextUrl = null
        p.pauseAtEndOfMediaItems = false
        if (loaded) {
            p.seekToNextMediaItem()
            p.removeMediaItem(0)
        } else {
            p.setMediaItem(mediaItem(url, info), startMs.coerceAtLeast(0))
            p.prepare()
        }
        p.playWhenReady = !paused
        // The service shows the notification and keeps the process alive while music plays (media3 moves it to
        // the foreground itself once the song plays). The user just tapped play, so the app is in front.
        runCatching { context.startService(Intent(context, ShontiMusicService::class.java)) }
            .onFailure { Log.w(TAG, "music service not started", it) }
    }

    fun pause() { exo?.pause() }
    fun resume() { exo?.play() }
    fun seekTo(positionMs: Long) { exo?.seekTo(positionMs.coerceAtLeast(0)) }

    fun stop() {
        exo?.stop()
        exo?.clearMediaItems()
        appContext?.let { runCatching { it.stopService(Intent(it, ShontiMusicService::class.java)) } }
    }

    /** Playing, or would be if it had sound to play (loading, or it just failed). */
    fun wantsToPlay(): Boolean = exo?.playWhenReady == true
    fun isPlaying(): Boolean = exo?.isPlaying == true

    /** The song ran out of loaded sound because the device is offline, and carries on by itself after that. */
    fun waitsForNetwork(): Boolean = exo?.playbackState == Player.STATE_BUFFERING && offlinePolicy?.isWaiting() == true
    fun positionMs(): Long = exo?.currentPosition ?: 0
    fun durationMs(): Long = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0

    /** 1: as recorded. Stays for what plays after this, until it is set again. */
    fun setSpeed(speed: Float) { exo?.takeIf { it.playbackParameters.speed != speed }?.setPlaybackSpeed(speed) }

    fun setListener(listener: MusicEngineListener) {
        this.listener = listener
    }
}

/** Holds the music session: media3 turns it into the notification + lock-screen controls (foreground while playing). */
class ShontiMusicService : MediaSessionService() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val dropPlaceholder = Runnable {
        // Nothing is playing (no source, error, paused): let the placeholder go. While a song plays, media3 has
        // replaced it with the real music notification (same id) and keeps the service in the foreground itself.
        val p = MusicAudioEngine.session?.player
        val active = p != null && p.playWhenReady &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
        if (!active) runCatching { androidx.core.app.ServiceCompat.stopForeground(this, androidx.core.app.ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    override fun onCreate() {
        super.onCreate()
        MusicAudioEngine.session?.let { addSession(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = MusicAudioEngine.session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        // A media key (Play on the remote) makes the system / media3 start this service with
        // startForegroundService(). If the song then has no source or fails before media3 posts its notification,
        // startForeground() was never called and Android kills the app ("did not then call startForeground()").
        // So go to the foreground at once with a placeholder under media3's notification id, and drop it after a
        // few seconds if nothing is playing.
        runCatching {
            androidx.core.app.ServiceCompat.startForeground(
                this, MUSIC_NOTIFICATION_ID, placeholderNotification(),
                if (android.os.Build.VERSION.SDK_INT >= 29) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
            handler.removeCallbacks(dropPlaceholder)
            handler.postDelayed(dropPlaceholder, 4_000)
        }.onFailure { Log.w("ShontiMusicService", "placeholder foreground failed", it) }
        return result
    }

    private fun placeholderNotification(): android.app.Notification {
        val manager = getSystemService(android.app.NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26 && manager?.getNotificationChannel(PLACEHOLDER_CHANNEL) == null) {
            manager?.createNotificationChannel(
                android.app.NotificationChannel(PLACEHOLDER_CHANNEL, "Music", android.app.NotificationManager.IMPORTANCE_LOW)
            )
        }
        return androidx.core.app.NotificationCompat.Builder(this, PLACEHOLDER_CHANNEL)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle("Shonti Music")
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(dropPlaceholder)
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // swiping the app away while paused ends the music; while playing it keeps going (like other players)
        val session = MusicAudioEngine.session
        if (session == null || !session.player.playWhenReady) stopSelf()
    }

    private companion object {
        /** media3's DefaultMediaNotificationProvider id, so its music notification replaces the placeholder. */
        const val MUSIC_NOTIFICATION_ID = 1001
        const val PLACEHOLDER_CHANNEL = "shonti_music_start"
    }
}
