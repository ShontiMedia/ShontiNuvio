package com.nuvio.tv.ui.screens.home

import android.content.Context

/**
 * ShontiNuvio: the time in the top corner of Home (idea from Nuvio Cha1m, 2026-12-08). On by default, switch on the
 * Shonti settings page. Drawn by [ShontiHomeStripOverlay]; follows the device's 12/24-hour setting.
 */
internal object ShontiHomeClock {
    private const val PREFS = "shonti_home"
    private const val KEY_CLOCK = "clock"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CLOCK, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CLOCK, on).apply()
    }
}
