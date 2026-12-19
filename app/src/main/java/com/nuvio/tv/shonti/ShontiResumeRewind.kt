package com.nuvio.tv.shonti

import android.content.Context
import android.os.SystemClock

/**
 * ShontiNuvio: "rewind after a pause" (idea from EasyVOD). After a pause of at least [MIN_PAUSE_MS], pressing play
 * goes back [REWIND_MS] first, so you catch the line you missed while away. On by default; Shonti page switch.
 */
object ShontiResumeRewind {
    private const val PREFS = "shonti_player"
    private const val KEY = "rewind_after_pause"
    const val MIN_PAUSE_MS = 30_000L
    const val REWIND_MS = 5_000L

    @Volatile
    private var pausedAt = 0L

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }

    fun onPaused() {
        pausedAt = SystemClock.elapsedRealtime()
    }

    /** How far to jump back now that play was pressed (0 = not at all). Clears the pause either way. */
    fun rewindOnResume(context: Context): Long {
        val at = pausedAt
        pausedAt = 0L
        if (at == 0L || !isEnabled(context)) return 0L
        return if (SystemClock.elapsedRealtime() - at >= MIN_PAUSE_MS) REWIND_MS else 0L
    }
}
