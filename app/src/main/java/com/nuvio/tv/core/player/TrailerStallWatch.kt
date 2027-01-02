package com.nuvio.tv.core.player

/** ShontiNuvio: tells when a trailer waits for data and none arrives, so a frozen picture doesn't stay on screen. */
class TrailerStallWatch(private val timeoutMs: Long) {
    private var bufferedMs = Long.MIN_VALUE
    private var sinceMs = 0L

    fun isStalled(nowMs: Long, waitingForData: Boolean, bufferedPositionMs: Long): Boolean {
        if (!waitingForData) {
            bufferedMs = Long.MIN_VALUE
            return false
        }
        if (bufferedPositionMs != bufferedMs) {
            bufferedMs = bufferedPositionMs
            sinceMs = nowMs
            return false
        }
        return nowMs - sinceMs >= timeoutMs
    }

    companion object {
        const val CHECK_INTERVAL_MS = 500L
        /** Trailers that start by themselves. */
        const val PREVIEW_TIMEOUT_MS = 4_000L
        /** Trailers and clips the viewer opened: closing those quickly is worse than waiting a little. */
        const val VIEWER_TIMEOUT_MS = 20_000L
    }
}
