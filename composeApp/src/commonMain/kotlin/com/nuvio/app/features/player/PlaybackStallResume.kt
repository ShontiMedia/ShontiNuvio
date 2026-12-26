package com.nuvio.app.features.player

internal enum class PlaybackSourceFailure {
    None,
    ClosedStream,

    /** The network went away: worth more than one try, unlike a source that closed the stream. */
    ConnectionLost,
    ReadPositionOutOfRange,
}

/**
 * Remembers where a source that already started playing should be reopened.
 * The prepare position is the value written to the player as startPositionMs.
 */
internal class PlaybackReopenSession(
    private val initialPositionMs: Long?,
) {
    var fallbackStartPositionMs: Long? = null
        private set
    var probeAttempted: Boolean = false
        private set
    var resumeGeneration: Int = 0
        private set
    /** How many times the source was reopened since it last played. */
    var reopenAttempts: Int = 0
        private set
    private var reopenDelayMs: Long = 0L

    fun onReady() {
        fallbackStartPositionMs = null
        reopenAttempts = 0
        reopenDelayMs = 0L
    }

    fun prepareStartPositionMs(decoderFallbackMs: Long? = null): Long? =
        decoderFallbackMs ?: fallbackStartPositionMs ?: initialPositionMs?.takeIf { it > 0L }

    fun isReopening(decoderFallbackMs: Long? = null): Boolean =
        decoderFallbackMs != null || fallbackStartPositionMs != null

    /** How long to wait before the prepare that follows; asked once per reopen. */
    fun takeReopenDelayMs(): Long = reopenDelayMs.also { reopenDelayMs = 0L }

    /** The viewer moved to another point while the reopen was waiting. */
    fun onMovedWhileWaiting(positionMs: Long) {
        if (fallbackStartPositionMs != null && positionMs > 0L) fallbackStartPositionMs = positionMs
    }

    /**
     * True when the source should be prepared again. A lost connection is tried again a few times, with growing
     * waits: longer when the device itself is [deviceOffline], so that a short Wi-Fi drop does not end playback,
     * and less when the device is online, where the source is more likely the one that failed.
     */
    fun onFailure(
        failure: PlaybackSourceFailure,
        positionMs: Long,
        durationMs: Long,
        deviceOffline: Boolean = false,
    ): Boolean {
        val waitingToReopenAtMs = fallbackStartPositionMs
        if (failure == PlaybackSourceFailure.ConnectionLost && waitingToReopenAtMs != null) {
            val attempts = if (deviceOffline) OFFLINE_REOPEN_ATTEMPTS else ONLINE_REOPEN_ATTEMPTS
            if (reopenAttempts >= attempts) return false
            reopenDelayMs = reopenAttempts * REOPEN_DELAY_STEP_MS
            reopenAttempts += 1
            resumeGeneration += 1
            return true
        }
        val reopenAtMs = stalledReopenPositionMs(
            failure = failure,
            positionMs = positionMs,
            durationMs = durationMs,
            resumeAlreadyAttempted = reopenAttempts > 0,
        ) ?: return false
        reopenAttempts = 1
        probeAttempted = true
        fallbackStartPositionMs = reopenAtMs
        resumeGeneration += 1
        return true
    }

    fun markMimeProbe() {
        probeAttempted = true
    }

    private companion object {
        const val ONLINE_REOPEN_ATTEMPTS = 3
        const val OFFLINE_REOPEN_ATTEMPTS = 6
        const val REOPEN_DELAY_STEP_MS = 2_000L
    }
}

internal fun stalledReopenPositionMs(
    failure: PlaybackSourceFailure,
    positionMs: Long,
    durationMs: Long,
    resumeAlreadyAttempted: Boolean,
): Long? {
    val stalled = failure != PlaybackSourceFailure.None
    if (!stalled || resumeAlreadyAttempted || durationMs <= 0L || positionMs < 0L) return null
    return positionMs
}

internal fun useVodCacheForSource(
    vodCacheEnabled: Boolean,
    youtubeChunked: Boolean,
    adaptive: Boolean,
    loopback: Boolean,
): Boolean = vodCacheEnabled && !youtubeChunked && !adaptive && !loopback
