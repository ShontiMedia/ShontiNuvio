package com.nuvio.app.shonti

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "מראה נטפליקס" on the phone Home (owner 2026-12-20, like the TV app's Netflix look): one large billboard card
 * with logo, genres and Play / My list, type chips on top, clean poster rows, big-number Top 10 rows, Netflix-style
 * continue watching and a quick sheet when a poster is tapped. Off by default since 2026-12-20 (owner); on = Netflix look.
 * Kept on this device only (not synced to the account), like the TV switch.
 */
object ShontiNetflixLook {
    // New key: build 117 shipped the look on by default and saved "1" for some users. The owner switched it off for
    // everyone on 2026-12-20, so the old value is ignored once and only a choice made after that counts.
    private const val KEY = "netflix_home_v2"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private var loaded = false

    /** Reads the saved switch once the app storage is ready (Android initializes it in onCreate). */
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        _enabled.value = ShontiStorage.getString(KEY) == "1"
    }

    fun setEnabled(enabled: Boolean) {
        loaded = true
        _enabled.value = enabled
        ShontiStorage.putString(KEY, if (enabled) "1" else "0")
    }
}
