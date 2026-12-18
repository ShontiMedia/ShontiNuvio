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
 *   next to it ([ShontiLiveSubsShadow]); a plain single stream gets a clear message instead of a second connection.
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
            }
        }
        else -> ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.Shadow
    }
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
            ShontiLiveSubsShadow.Kind.SingleStream -> ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.MpvSingleStream
            ShontiLiveSubsShadow.Kind.Unknown -> ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.ShadowFailed
        }
    }
}

private fun PlayerRuntimeController.releaseShontiLiveSubsShadow() {
    shontiLiveSubsProbe?.cancel()
    shontiLiveSubsProbe = null
    shontiLiveSubsShadow?.release()
    shontiLiveSubsShadow = null
}

/** Decode to PCM ([enabled]) or allow passthrough again, in place, without rebuilding the player. */
private fun PlayerRuntimeController.applyShontiLiveSubsPcm(enabled: Boolean) {
    val sink = playbackSpeedAwareAudioSink ?: return
    if (!sink.setLiveSubsForcePcm(enabled)) return
    Log.i(PlayerRuntimeController.TAG, "live subtitles: ${if (enabled) "decoding audio to PCM" else "passthrough allowed again"}")
    val settings = currentPlayerSettingsForReport
    // Force AC-3 makes FFmpeg re-encode to AC-3 for the receiver, which can't be read either.
    ffmpegAudioRenderer?.setForceOpticalPassthrough(
        !enabled && !sink.isBluetoothForcePcm() && settings.forceOpticalPassthrough && settings.decoderPriority != 0
    )
    sink.notifyAudioProcessingRequirementChanged()
    _exoPlayer?.let { player ->
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().build()
    }
}

internal fun PlayerRuntimeController.stopShontiLiveSubsAudio() {
    releaseShontiLiveSubsShadow()
    applyShontiLiveSubsPcm(false)
    ShontiLiveSubs.audioRoute = ShontiLiveSubs.AudioRoute.Player
}
