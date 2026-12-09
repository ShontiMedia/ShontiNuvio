package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.reshaped.livetv.LiveTvPlaybackRegistry
import kotlinx.coroutines.launch

/**
 * A Live TV channel that already played and then waits for data that never comes.
 *
 * The startup watchdogs stop once the first frame is shown, so a channel whose source
 * dropped mid-play used to spin forever. After [STALL_MS] of "paused for cache" with no
 * growth in the demuxer cache, the channel is reopened at the live edge, at most once per
 * [MIN_RESTART_GAP_MS].
 */
internal object LiveStallPolicy {
    const val POLL_MS = 500L
    const val STALL_MS = 12_000L
    const val MIN_RESTART_GAP_MS = 60_000L
    private const val MIN_CACHE_GROWTH_SEC = 0.25

    data class State(val ticks: Int = 0, val lastCacheSec: Double = 0.0, val lastRestartAt: Long = Long.MIN_VALUE / 2)

    /** Returns the next state and whether to restart now. */
    fun step(state: State, stalled: Boolean, cacheSec: Double, now: Long): Pair<State, Boolean> {
        if (!stalled) return State(lastCacheSec = cacheSec, lastRestartAt = state.lastRestartAt) to false
        val growing = cacheSec > state.lastCacheSec + MIN_CACHE_GROWTH_SEC
        val ticks = if (growing) 0 else state.ticks + 1
        val next = state.copy(ticks = ticks, lastCacheSec = maxOf(cacheSec, state.lastCacheSec))
        if (ticks * POLL_MS >= STALL_MS && now - state.lastRestartAt >= MIN_RESTART_GAP_MS) {
            return State(lastRestartAt = now) to true
        }
        return next to false
    }
}

private fun PlayerRuntimeController.liveStallEligible(): Boolean =
    hasRenderedFirstFrame &&
        !isReleasingPlayer &&
        !isInBackground &&
        !userPausedManually &&
        _uiState.value.error == null &&
        LiveTvPlaybackRegistry.isLiveTv(currentStreamUrl)

internal fun PlayerRuntimeController.maybeRestartStalledLiveMpv(view: NuvioMpvSurfaceView) {
    val eligible = liveStallEligible()
    stepLiveStall(
        stalled = eligible && view.isPausedForCacheNow(),
        cacheSec = if (eligible) view.demuxerCacheDurationSec() else 0.0,
    )
}

/** ExoPlayer: buffering while asked to play, and the buffered position no longer moves. */
internal fun PlayerRuntimeController.maybeRestartStalledLiveExo(player: androidx.media3.exoplayer.ExoPlayer) {
    val eligible = liveStallEligible()
    stepLiveStall(
        stalled = eligible && player.playWhenReady && player.playbackState == androidx.media3.common.Player.STATE_BUFFERING,
        cacheSec = if (eligible) player.bufferedPosition / 1000.0 else 0.0,
    )
}

private fun PlayerRuntimeController.stepLiveStall(stalled: Boolean, cacheSec: Double) {
    val (next, restart) = LiveStallPolicy.step(liveStallState, stalled, cacheSec, SystemClock.elapsedRealtime())
    liveStallState = next
    if (!restart) return
    Log.w(PlayerRuntimeController.TAG, "Live channel stalled ${LiveStallPolicy.STALL_MS}ms; reopening at the live edge")
    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        showRecoveryOverlay()
        releasePlayer(flushPlaybackState = false)
        reinitializeCurrentStream(startPaused = false)
    }
}
