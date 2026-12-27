package com.nuvio.tv.ui.screens.player

/** How long the next-episode card waits before it plays, so the viewer can cancel (after AsafNuvio, GPL-3). */
internal object NextEpisodeCountdown {
    private const val SECONDS = 5L
    private const val LEAST_SECONDS = 3L

    /** Shorter near the end, so the last picture doesn't stand long; an unknown length counts as far from the end. */
    fun seconds(userInitiated: Boolean, positionMs: Long, durationMs: Long): Int {
        if (userInitiated) return LEAST_SECONDS.toInt()
        if (durationMs <= 0L) return SECONDS.toInt()
        val left = (durationMs - positionMs).coerceAtLeast(0L)
        return ((left + 999L) / 1_000L).coerceIn(LEAST_SECONDS, SECONDS).toInt()
    }
}
