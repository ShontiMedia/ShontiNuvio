package com.nuvio.app.shonti

import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * ShontiNuvio: "rewind after a pause" (idea from EasyVOD). After a pause of at least [MIN_PAUSE_MS], pressing play
 * goes back [REWIND_MS] first, so you catch the line you missed while away. On by default; switch in subtitle
 * settings next to "show subtitles on rewind".
 */
object ShontiResumeRewind {
    private const val KEY = "rewind_after_pause"
    const val MIN_PAUSE_MS = 30_000L
    const val REWIND_MS = 5_000L

    private var pausedAt: TimeMark? = null

    fun isEnabled(): Boolean = ShontiStorage.getString(KEY) != "0"

    fun setEnabled(enabled: Boolean) = ShontiStorage.putString(KEY, if (enabled) "1" else "0")

    fun onPaused() {
        pausedAt = TimeSource.Monotonic.markNow()
    }

    /** How far to jump back now that play was pressed (0 = not at all). Clears the pause either way. */
    fun rewindOnResume(): Long {
        val at = pausedAt
        pausedAt = null
        if (at == null || !isEnabled()) return 0L
        return if (at.elapsedNow().inWholeMilliseconds >= MIN_PAUSE_MS) REWIND_MS else 0L
    }
}
