package com.nuvio.app.features.music

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.darwin.NSObjectProtocol
import kotlin.time.TimeSource

/**
 * iPhone music sound: one AVPlayer (a second one only loads the next song), the "playback" audio session (keeps
 * playing with the screen locked; Info.plist already has UIBackgroundModes audio), Now Playing info and the lock-screen / headset buttons.
 */
@OptIn(ExperimentalForeignApi::class)
actual object MusicAudioEngine {
    private var player: AVPlayer? = null
    private var listener: MusicEngineListener? = null
    private var observers: List<NSObjectProtocol> = emptyList()
    private var info: MusicNowPlaying? = null
    private var commandsReady = false
    private var failureReported = false
    /** The next song, loading in a second, silent player. */
    private var nextPlayer: AVPlayer? = null
    private var nextUrl: String? = null
    /** The current song was told to load to its end. */
    private var loadsAhead = false
    private val clock = TimeSource.Monotonic.markNow()
    /** When it was last seen playing (or told to): a failure right after that means it should carry on. */
    private var playingAtMs = Long.MIN_VALUE / 2
    /** Where the sound was when it last moved, and when: a stream that lost its network can hang without failing. */
    private var movedToMs = -1L
    private var movedAtMs = 0L
    private var speed = 1f

    actual fun setListener(listener: MusicEngineListener) {
        this.listener = listener
    }

    actual fun play(url: String, info: MusicNowPlaying, startMs: Long, paused: Boolean) {
        val nsUrl = NSURL.URLWithString(url) ?: run {
            // After this call has returned, like every other failure.
            NSOperationQueue.mainQueue.addOperationWithBlock { listener?.onError("bad url") }
            return
        }
        activateSession()
        setUpRemoteCommands()
        removeObservers()
        failureReported = false
        this.info = info
        loadsAhead = false
        // Loaded already as the next song, unless it failed meanwhile.
        val waiting = nextPlayer.takeIf { nextUrl == url && startMs <= 0 && it?.currentItem?.status != AVPlayerItemStatusFailed }
        val waitingItem = waiting?.currentItem
        if (waitingItem == null) clearNext()
        nextPlayer = null
        nextUrl = null
        val item = waitingItem ?: AVPlayerItem(uRL = nsUrl)
        val center = NSNotificationCenter.defaultCenter
        observers = listOf(
            center.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, item, NSOperationQueue.mainQueue) { _ ->
                listener?.onEnded()
            },
            center.addObserverForName(AVPlayerItemFailedToPlayToEndTimeNotification, item, NSOperationQueue.mainQueue) { _ ->
                reportFailure()
            },
        )
        val current = player
        if (waitingItem != null) {
            current?.pause()
            current?.replaceCurrentItemWithPlayerItem(null)
            player = waiting
        } else if (current == null) {
            player = AVPlayer(playerItem = item)
        } else {
            current.replaceCurrentItemWithPlayerItem(item)
        }
        if (startMs > 0) player?.seekToTime(CMTimeMakeWithSeconds(startMs / 1000.0, 1000))
        if (paused) player?.pause() else startPlaying()
        updateNowPlaying(startMs / 1000.0)
    }

    actual fun prepareNext(url: String, info: MusicNowPlaying): Boolean {
        val nsUrl = NSURL.URLWithString(url) ?: return false
        nextPlayer = AVPlayer(playerItem = AVPlayerItem(uRL = nsUrl))
        nextUrl = url
        return true
    }

    actual fun clearNext() {
        nextPlayer?.replaceCurrentItemWithPlayerItem(null)
        nextPlayer = null
        nextUrl = null
    }

    // Not known here: the next song is looked up near the end of this one.
    actual fun isLoadedToEnd(): Boolean = false

    private fun startPlaying() {
        player?.play()
        if (speed != 1f) player?.rate = speed
        playingAtMs = now()
        movedToMs = -1L
        movedAtMs = now()
    }

    private fun now(): Long = clock.elapsedNow().inWholeMilliseconds

    actual fun pause() {
        player?.pause()
        playingAtMs = Long.MIN_VALUE / 2
        updateNowPlaying()
    }

    actual fun resume() {
        activateSession()
        startPlaying()
        updateNowPlaying()
    }

    actual fun seekTo(positionMs: Long) {
        player?.seekToTime(CMTimeMakeWithSeconds(positionMs / 1000.0, 1000))
        updateNowPlaying(positionMs / 1000.0)
    }

    actual fun stop() {
        clearNext()
        removeObservers()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        info = null
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    actual fun isPlaying(): Boolean = (player?.rate ?: 0f) > 0f

    // A failed song's rate is already 0. Unplugged headphones or a phone call also stop it, without [pause]: by
    // the time a link gives out after that, it hasn't been playing for a while, and it must stay quiet.
    actual fun wantsToPlay(): Boolean = isPlaying() || now() - playingAtMs < 2_000

    // AVPlayer waits for the network by itself; when it gives up, or hangs, [MusicPlayer] takes over.
    actual fun waitsForNetwork(): Boolean = false

    actual fun positionMs(): Long {
        val p = player ?: return 0
        val at = seconds(p.currentTime().useContents { if (timescale > 0) value.toDouble() / timescale else 0.0 })
        if (p.currentItem?.status == AVPlayerItemStatusFailed) {
            reportFailure()
        } else if (p.rate > 0f) {
            playingAtMs = now()
            // Only once it plays, so that it doesn't start later for it. A request: iOS decides how much it loads.
            if (at > 0 && !loadsAhead) {
                loadsAhead = true
                p.currentItem?.preferredForwardBufferDuration = LOAD_AHEAD_SECONDS
            }
            if (at != movedToMs) {
                movedToMs = at
                movedAtMs = now()
            } else if (now() - movedAtMs > STALLED_MS) {
                reportFailure()
            }
        }
        return at
    }

    actual fun durationMs(): Long {
        val item = player?.currentItem ?: return 0
        return seconds(item.duration.useContents { if (timescale > 0) value.toDouble() / timescale else 0.0 })
    }

    /** Setting the rate of a paused player starts it. */
    actual fun setSpeed(speed: Float) {
        if (speed == this.speed) return
        this.speed = speed
        if (isPlaying()) player?.rate = speed
        updateNowPlaying()
    }

    private const val STALLED_MS = 20_000L
    private const val LOAD_AHEAD_SECONDS = 30 * 60.0

    private fun seconds(value: Double): Long =
        if (value.isNaN() || value.isInfinite() || value < 0) 0 else (value * 1000).toLong()

    private fun reportFailure() {
        if (failureReported) return
        failureReported = true
        listener?.onError("playback failed")
    }

    private fun activateSession() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, null)
        session.setActive(true, null)
    }

    private fun removeObservers() {
        val center = NSNotificationCenter.defaultCenter
        observers.forEach { center.removeObserver(it) }
        observers = emptyList()
    }

    private fun updateNowPlaying(elapsedSeconds: Double? = null) {
        val now = info ?: return
        val elapsed = elapsedSeconds ?: (positionMs() / 1000.0)
        val duration = durationMs().takeIf { it > 0 } ?: now.durationMs
        val map = mutableMapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to now.title,
            MPMediaItemPropertyArtist to now.artist,
            MPNowPlayingInfoPropertyElapsedPlaybackTime to elapsed,
            MPNowPlayingInfoPropertyPlaybackRate to if (isPlaying()) speed.toDouble() else 0.0,
        )
        now.album?.let { map[MPMediaItemPropertyAlbumTitle] = it }
        if (duration > 0) map[MPMediaItemPropertyPlaybackDuration] = duration / 1000.0
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = map
    }

    private fun setUpRemoteCommands() {
        if (commandsReady) return
        commandsReady = true
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.addTargetWithHandler { _ ->
            resume(); MPRemoteCommandHandlerStatusSuccess
        }
        center.pauseCommand.addTargetWithHandler { _ ->
            pause(); MPRemoteCommandHandlerStatusSuccess
        }
        center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            listener?.onRemotePlayPause(); MPRemoteCommandHandlerStatusSuccess
        }
        center.nextTrackCommand.addTargetWithHandler { _ ->
            listener?.onRemoteNext(); MPRemoteCommandHandlerStatusSuccess
        }
        center.previousTrackCommand.addTargetWithHandler { _ ->
            listener?.onRemotePrevious(); MPRemoteCommandHandlerStatusSuccess
        }
        center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val position = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime
            if (position == null) {
                MPRemoteCommandHandlerStatusCommandFailed
            } else {
                seekTo((position * 1000).toLong()); MPRemoteCommandHandlerStatusSuccess
            }
        }
    }
}
