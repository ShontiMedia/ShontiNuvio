package com.nuvio.tv.ui.screens.player

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Gives Shonti live TV AI subtitles audio they can read, for as long as they run:
 * - ExoPlayer: the channel is decoded to PCM instead of going to the receiver encoded (passthrough), switched in
 *   place like the Bluetooth route, and passthrough comes back when the subtitles stop.
 * - mpv (the Live TV default): mpv gives the app no audio, so a silent audio-only copy of an HLS/DASH channel plays
 *   next to it ([ShontiLiveSubsShadow]). A plain single stream is not opened twice (one-connection IPTV accounts):
 *   that channel is reopened in ExoPlayer once instead, and if ExoPlayer can't show it the Live TV failover goes
 *   back to mpv and the message says why.
 */
internal fun PlayerRuntimeController.observeShontiLiveSubsAudio() {
    scope.launch {
        ShontiLiveSubs.active.collectLatest { active ->
            if (!active) {
                stopShontiLiveSubsAudio()
                return@collectLatest
            }
            shontiLiveSubsShadowStarts = 0
            while (true) {
                tickShontiLiveSubsAudio()
                delay(2_000L)
            }
        }
    }
}

private fun PlayerRuntimeController.tickShontiLiveSubsAudio() {
    applyShontiLiveDubDuck(ShontiLiveDub.ducking)
    val url = currentStreamUrl
    if (!isUsingMpvEngine()) {
        releaseShontiLiveSubsShadow()
        applyShontiLiveSubsPcm(true)
        ShontiLiveSubs.audioRoute = if (playbackSpeedAwareAudioSink?.isDirectPlaybackActive() == true) {
            ShontiLiveSubs.AudioRoute.Passthrough
        } else {
            ShontiLiveSubs.AudioRoute.Player
        }
        return
    }
    val shadow = shontiLiveSubsShadow
    if (shadow != null && shadow.url != url) {
        // A zap: follow the new channel.
        releaseShontiLiveSubsShadow()
        shontiLiveSubsShadowStarts = 0
    }
    val current = shontiLiveSubsShadow
    when {
        current == null -> if (shontiLiveSubsProbe?.isActive != true && shontiLiveSubsShadowStarts < 3) {
            startShontiLiveSubsShadow(url)
        }
        current.failed -> {
            releaseShontiLiveSubsShadow()
            if (shontiLiveSubsShadowStarts < 3) {
                startShontiLiveSubsShadow(url)
            } else {
                ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.ShadowFailed
                reopenInExoPlayerForLiveSubs(url)
            }
        }
        else -> {
            ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.Shadow
            maybeHoldPictureForLiveDub()
        }
    }
}

/** When to hold the picture back for the live dub: once per opened channel, and never against the viewer's own pause. */
internal fun shouldHoldPictureForLiveDub(
    syncOn: Boolean,
    dubbing: Boolean,
    alreadyHeld: Boolean,
    pictureShown: Boolean,
    pausedByViewer: Boolean,
    inBackground: Boolean,
): Boolean = syncOn && dubbing && !alreadyHeld && pictureShown && !pausedByViewer && !inBackground

/**
 * Pauses only the picture (mpv) for the chosen seconds. The dub hears the channel through the silent copy, which stays
 * live, so afterwards the picture and its original sound run that much later and the Hebrew voice lands closer to them.
 * Only on this route: where the dub listens to the player itself, a pause would stop the dub as well. Turning the dub
 * off and on again doesn't hold twice: the picture is still behind.
 */
private fun PlayerRuntimeController.maybeHoldPictureForLiveDub() {
    val view = mpvView ?: return
    val hold = shouldHoldPictureForLiveDub(
        syncOn = ShontiLiveDub.isSyncPicture(context),
        dubbing = ShontiLiveDub.status.value == ShontiLiveDub.Status.Dubbing,
        alreadyHeld = shontiDubPictureHeld,
        pictureShown = hasRenderedFirstFrame && view.isPlayingNow(),
        pausedByViewer = userPausedManually,
        inBackground = isInBackground,
    )
    if (!hold) return
    shontiDubPictureHeld = true
    val seconds = ShontiLiveDub.syncSeconds(context)
    Log.i(PlayerRuntimeController.TAG, "live dub: holding the picture back ${seconds}s")
    shontiDubPictureHoldJob = scope.launch {
        view.setPaused(true)
        ShontiLiveDub.pictureHold.value = seconds
        try {
            delay(seconds * 1_000L)
        } finally {
            ShontiLiveDub.pictureHold.value = 0
            if (mpvView === view && !userPausedManually && !isInBackground) view.setPaused(false)
        }
    }
}

/** The channel was opened (again) at the live edge: the next dub on it holds the picture back anew. */
internal fun PlayerRuntimeController.resetShontiDubPictureHold() {
    shontiDubPictureHoldJob?.cancel()
    shontiDubPictureHoldJob = null
    shontiDubPictureHeld = false
}

private fun PlayerRuntimeController.startShontiLiveSubsShadow(url: String) {
    // A plain single stream stays one: don't look at it again until the next channel.
    if (ShontiLiveSubs.audioRoute == ShontiLiveSubs.AudioRoute.MpvSingleStream && shontiLiveSubsShadowStarts > 0) return
    val headers = currentHeaders
    shontiLiveSubsShadowStarts++
    shontiLiveSubsProbe = scope.launch {
        val (kind, resolved) = withContext(Dispatchers.IO) { ShontiLiveSubsShadow.probe(url, headers) }
        if (!ShontiLiveSubs.active.value || currentStreamUrl != url || !isUsingMpvEngine()) return@launch
        when (kind) {
            ShontiLiveSubsShadow.Kind.Hls, ShontiLiveSubsShadow.Kind.Dash -> {
                val shadow = ShontiLiveSubsShadow(context, url, headers)
                runCatching { shadow.start(kind, resolved) }.onFailure {
                    Log.w(PlayerRuntimeController.TAG, "live subs silent copy did not start", it)
                    shadow.release()
                    ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.ShadowFailed
                    return@launch
                }
                shontiLiveSubsShadow = shadow
                ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.Shadow
            }
            ShontiLiveSubsShadow.Kind.SingleStream -> {
                ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.MpvSingleStream
                reopenInExoPlayerForLiveSubs(url)
            }
            ShontiLiveSubsShadow.Kind.Unknown -> {
                ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.ShadowFailed
                reopenInExoPlayerForLiveSubs(url)
            }
        }
    }
}

/**
 * Plays [url] in ExoPlayer, where the subtitles can hear it, once per channel. ExoPlayer reads the channel's own
 * connection (no second one), and the Live TV failover returns to mpv if it shows no picture; then the "turn off mpv"
 * message stays the answer for that channel.
 */
private fun PlayerRuntimeController.reopenInExoPlayerForLiveSubs(url: String) {
    if (shontiLiveSubsExoTriedUrl == url || currentStreamUrl != url || !isUsingMpvEngine()) return
    shontiLiveSubsExoTriedUrl = url
    Log.i(PlayerRuntimeController.TAG, "live subtitles: reopening this channel in ExoPlayer to hear it")
    releaseShontiLiveSubsShadow()
    switchToInternalPlayerEngine(com.nuvio.tv.data.local.InternalPlayerEngine.EXOPLAYER, reason = "live-subs")
}

private fun PlayerRuntimeController.releaseShontiLiveSubsShadow() {
    shontiLiveSubsProbe?.cancel()
    shontiLiveSubsProbe = null
    shontiLiveSubsShadow?.release()
    shontiLiveSubsShadow = null
}

private fun PlayerRuntimeController.applyShontiLiveSubsPcm(enabled: Boolean) =
    setShontiDecodedAudio("live-subs", enabled)

/**
 * Decode to PCM while a Shonti feature named [reason] needs the decoded audio, or allow passthrough again once none
 * does, in place, without rebuilding the player (like the Bluetooth route).
 */
internal fun PlayerRuntimeController.setShontiDecodedAudio(reason: String, enabled: Boolean) {
    val sink = playbackSpeedAwareAudioSink ?: return
    if (!sink.setShontiForcePcm(reason, enabled)) return
    val decoding = sink.isShontiForcePcm()
    Log.i(PlayerRuntimeController.TAG, "shonti decoded audio ($reason): ${if (decoding) "decoding to PCM" else "passthrough allowed again"}")
    val settings = currentPlayerSettingsForReport
    // Force AC-3 makes FFmpeg re-encode to AC-3 for the receiver, which can't be read or changed either.
    ffmpegAudioRenderer?.setForceOpticalPassthrough(
        !decoding && !sink.isBluetoothForcePcm() && settings.forceOpticalPassthrough && settings.decoderPriority != 0
    )
    sink.notifyAudioProcessingRequirementChanged()
    _exoPlayer?.let { player ->
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().build()
    }
}

/** Turns the channel down under the live dub's Hebrew voice, in whichever engine plays it; back up when it stops. */
private fun PlayerRuntimeController.applyShontiLiveDubDuck(on: Boolean) {
    val gain = if (on) ShontiLiveDub.DUCK else 1f
    _exoPlayer?.let { if (it.volume != gain) it.volume = gain }
    mpvView?.setShontiDuck(gain)
}

internal fun PlayerRuntimeController.stopShontiLiveSubsAudio() {
    applyShontiLiveDubDuck(false)
    // Dub switched off in the middle of a hold: the picture goes on right away.
    shontiDubPictureHoldJob?.cancel()
    shontiDubPictureHoldJob = null
    releaseShontiLiveSubsShadow()
    applyShontiLiveSubsPcm(false)
    ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.Player
}
