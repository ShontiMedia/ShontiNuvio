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

/**
 * iPhone music sound: one AVPlayer, the "playback" audio session (keeps playing with the screen locked;
 * Info.plist already has UIBackgroundModes audio), Now Playing info and the lock-screen / headset buttons.
 */
@OptIn(ExperimentalForeignApi::class)
actual object MusicAudioEngine {
    private var player: AVPlayer? = null
    private var listener: MusicEngineListener? = null
    private var observers: List<NSObjectProtocol> = emptyList()
    private var info: MusicNowPlaying? = null
    private var commandsReady = false
    private var failureReported = false

    actual fun setListener(listener: MusicEngineListener) {
        this.listener = listener
    }

    actual fun play(url: String, info: MusicNowPlaying) {
        val nsUrl = NSURL.URLWithString(url) ?: run {
            listener?.onError("bad url")
            return
        }
        activateSession()
        setUpRemoteCommands()
        removeObservers()
        failureReported = false
        this.info = info
        val item = AVPlayerItem(uRL = nsUrl)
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
        if (current == null) {
            player = AVPlayer(playerItem = item)
        } else {
            current.replaceCurrentItemWithPlayerItem(item)
        }
        player?.play()
        updateNowPlaying()
    }

    actual fun pause() {
        player?.pause()
        updateNowPlaying()
    }

    actual fun resume() {
        activateSession()
        player?.play()
        updateNowPlaying()
    }

    actual fun seekTo(positionMs: Long) {
        player?.seekToTime(CMTimeMakeWithSeconds(positionMs / 1000.0, 1000))
        updateNowPlaying(positionMs / 1000.0)
    }

    actual fun stop() {
        removeObservers()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        info = null
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    actual fun isPlaying(): Boolean = (player?.rate ?: 0f) > 0f

    actual fun positionMs(): Long {
        val p = player ?: return 0
        if (p.currentItem?.status == AVPlayerItemStatusFailed) reportFailure()
        return seconds(p.currentTime().useContents { if (timescale > 0) value.toDouble() / timescale else 0.0 })
    }

    actual fun durationMs(): Long {
        val item = player?.currentItem ?: return 0
        return seconds(item.duration.useContents { if (timescale > 0) value.toDouble() / timescale else 0.0 })
    }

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
            MPNowPlayingInfoPropertyPlaybackRate to if (isPlaying()) 1.0 else 0.0,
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
