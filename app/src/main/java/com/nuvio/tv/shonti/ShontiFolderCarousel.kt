package com.nuvio.tv.shonti

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ShontiNuvio: folder rows on Home as a carousel (idea from Eclipse TV): bigger cards, the focused folder in
 * the middle, the ones beside it turned and dimmed, and "3 / 12" next to the row name. Affects the folder rows
 * of the Netflix-style and Classic Home. Off by default (owner, 2026-12-20); the Shonti page switch turns it on.
 */
object ShontiFolderCarousel {
    private const val PREFS = "shonti_home"
    private const val KEY = "folder_carousel"

    /** Card size against the plain row. */
    const val CARD_SCALE = 1.22f

    private val _enabled = MutableStateFlow<Boolean?>(null)

    fun enabled(context: Context): StateFlow<Boolean?> {
        if (_enabled.value == null) {
            _enabled.value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
        }
        return _enabled.asStateFlow()
    }

    fun isEnabled(context: Context): Boolean = enabled(context).value == true

    fun setEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        _enabled.value = on
    }
}
