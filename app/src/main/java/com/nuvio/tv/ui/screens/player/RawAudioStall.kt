package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Some boxes accept raw DTS, DTS-HD or TrueHD for the TV and never play it. The player then says "playing", the
 * buffer is full and the clock stands still, with no error to recover from.
 */
internal object RawAudioStallPolicy {

    const val CHECK_MS = 1_000L

    /** Longer than a TV needs to lock on to a new sound format. */
    const val STALL_MS = 6_000L
    private const val MIN_BUFFERED_AHEAD_MS = 2_000L
    private const val MOVED_MS = 50L

    /** How long the clock has stood still under raw audio, given the [previousMs] of the last check. */
    fun stalledMs(
        previousMs: Long,
        rawAudio: Boolean,
        isPlaying: Boolean,
        tunneled: Boolean,
        lastPositionMs: Long?,
        positionMs: Long,
        bufferedPositionMs: Long,
    ): Long {
        val waiting = rawAudio && isPlaying && !tunneled && lastPositionMs != null &&
            kotlin.math.abs(positionMs - lastPositionMs) < MOVED_MS &&
            bufferedPositionMs - positionMs >= MIN_BUFFERED_AHEAD_MS
        return if (waiting) previousMs + CHECK_MS else 0L
    }
}

/**
 * Formats that stalled on an output, until the app closes. One stall may be a TV that was slow to wake up, so a
 * format is decoded from the start only after it stalled in two different streams.
 */
internal class RawAudioStallMemory {
    private val streams = mutableMapOf<Pair<String, String>, MutableSet<String>>()

    @Synchronized
    fun noteStall(route: String, mime: String, streamUrl: String) {
        streams.getOrPut(route to mime) { mutableSetOf() }.add(streamUrl)
    }

    @Synchronized
    fun decodedFormats(route: String?): Set<String> =
        streams.filter { (key, urls) -> key.first == route && urls.size >= 2 }.keys.map { it.second }.toSet()
}

internal val rawAudioStallMemory = RawAudioStallMemory()

/** Watches a ready player and rebuilds it with the audio decoded in the app when raw audio stops its clock. */
@OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.watchForRawAudioStall() {
    if (rawAudioStallJob?.isActive == true && rawAudioStallPlayer === _exoPlayer) return
    val player = _exoPlayer ?: return
    // Without the app's decoders there is nothing to fall back to.
    if (hasTriedAudioPcmFallback || cachedDecoderPriority == 0) return
    rawAudioStallJob?.cancel()
    rawAudioStallPlayer = player
    rawAudioStallJob = scope.launch {
        var stalledMs = 0L
        var lastPositionMs: Long? = null
        while (isActive) {
            delay(RawAudioStallPolicy.CHECK_MS)
            if (_exoPlayer !== player || isReleasingPlayer) return@launch
            val sink = playbackSpeedAwareAudioSink ?: return@launch
            val positionMs = player.currentPosition
            stalledMs = RawAudioStallPolicy.stalledMs(
                previousMs = stalledMs,
                rawAudio = sink.isDirectPlaybackActive(),
                isPlaying = player.isPlaying,
                tunneled = player.isTunnelingEnabled,
                lastPositionMs = lastPositionMs,
                positionMs = positionMs,
                bufferedPositionMs = player.bufferedPosition,
            )
            lastPositionMs = positionMs
            if (stalledMs < RawAudioStallPolicy.STALL_MS) continue

            val mime = sink.activeInputFormat?.sampleMimeType
            val route = currentAudioOutputRoute?.key
            Log.w(
                PlayerRuntimeController.TAG,
                "RAW_AUDIO_STALL: $mime on $route stood still at ${positionMs}ms; decoding the audio in the app"
            )
            if (mime != null && route != null) rawAudioStallMemory.noteStall(route, mime, currentStreamUrl)
            rebuildWithDecodedAudio(positionMs)
            return@launch
        }
    }
}

private fun PlayerRuntimeController.rebuildWithDecodedAudio(positionMs: Long) {
    hasTriedAudioPcmFallback = true
    pendingAudioPcmFallbackRebuild = true
    val paused = userPausedManually
    showRecoveryOverlay()
    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        releasePlayer(flushPlaybackState = false)
        if (positionMs > 0L) _uiState.update { it.copy(pendingSeekPosition = positionMs) }
        reinitializeCurrentStream(startPaused = paused)
    }
}
