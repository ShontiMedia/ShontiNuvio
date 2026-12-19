package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val COMMENTATOR_PCM_REASON = "commentator"

// Far below anything audible: the FFmpeg downmix mixes the centre channel in at this level.
private const val COMMENTATOR_CENTER_MIX_DB = -60

/**
 * "השתק שדרן" (owner 2026-12-18, like some TVs do for sports): silences the 5.1 centre channel, where the
 * commentator sits, for this playback only (a film's dialogue is there too, so it never carries over).
 * ExoPlayer: [CommentatorMuteAudioProcessor] on decoded PCM (passthrough paused meanwhile), or the FFmpeg downmix's
 * centre level when FFmpeg already downmixes. mpv: a pan filter. Stereo audio has no separate commentator channel.
 */
internal fun PlayerRuntimeController.applyCommentatorMute(enabled: Boolean) {
    Log.i(PlayerRuntimeController.TAG, "commentator mute ${if (enabled) "on" else "off"}")
    val wasActive = commentatorMuteAudioProcessor.isEnabled()
    commentatorMuteAudioProcessor.setEnabled(enabled)
    _uiState.update { it.copy(commentatorMute = enabled) }
    setShontiDecodedAudio(COMMENTATOR_PCM_REASON, enabled)
    applyCommentatorMuteToFfmpeg(ffmpegAudioRenderer)
    if (wasActive != enabled) {
        playbackSpeedAwareAudioSink?.notifyAudioProcessingRequirementChanged()
        _exoPlayer?.let { player ->
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().build()
        }
    }
    commentatorMuteJob?.cancel()
    commentatorMuteJob = null
    if (!enabled) {
        mpvView?.applyCommentatorMute(false)
        _uiState.update { it.copy(commentatorMuteHasCentre = null) }
        return
    }
    // Tracks, channels and the engine can change while it is on: keep it applied and the hint right.
    commentatorMuteJob = scope.launch {
        while (true) {
            val hasCentre = if (isUsingMpvEngine()) {
                mpvView?.applyCommentatorMute(true)
            } else {
                setShontiDecodedAudio(COMMENTATOR_PCM_REASON, true)
                val state = _uiState.value
                state.audioTracks.getOrNull(state.selectedAudioTrackIndex)?.channelCount
                    ?.takeIf { it > 0 }
                    ?.let { commentatorMuteAudioProcessor.hasCentre(it) }
            }
            _uiState.update { it.copy(commentatorMuteHasCentre = hasCentre) }
            delay(2_000L)
        }
    }
}

/** The FFmpeg renderer downmixes before the processors see the audio: turn its centre level right down. */
internal fun PlayerRuntimeController.applyCommentatorMuteToFfmpeg(renderer: FfmpegAudioRenderer?) {
    renderer ?: return
    if (commentatorMuteAudioProcessor.isEnabled()) {
        renderer.setCenterMixLevelDb(COMMENTATOR_CENTER_MIX_DB)
        renderer.setForceOpticalPassthrough(false)
    } else {
        renderer.setCenterMixLevelDb(_uiState.value.centerMixLevelDb)
    }
}
