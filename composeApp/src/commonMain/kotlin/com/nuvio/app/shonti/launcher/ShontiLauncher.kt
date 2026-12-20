package com.nuvio.app.shonti.launcher

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** An app on the tablet that can be opened from ShontiNuvio. */
data class LauncherApp(
    val packageName: String,
    val label: String,
    /** Placed first, by the person. */
    val pinned: Boolean = false,
    /** Not in the Home row (still on the Apps page, dimmed). */
    val hidden: Boolean = false,
)

/**
 * "Shonti as the home screen" on Android tablets (owner request 2026-12-20, like the TV app's launcher mode).
 * Off by default. Android itself sends the Home button to the chosen Home app, so no accessibility service is used.
 * Never supported on iPhone and iPad: iOS has no way to replace the home screen.
 */
internal expect object ShontiLauncher {
    /** An Android tablet. False on phones, TVs and iOS: the setting is not shown there. */
    val isSupported: Boolean

    /** The switch in the Shonti settings. */
    val enabled: StateFlow<Boolean>

    /** Android sends the Home button to ShontiNuvio right now. */
    val isDefaultHome: StateFlow<Boolean>

    /** Installed apps in the order they are shown. Empty while the switch is off. */
    val apps: StateFlow<List<LauncherApp>>

    /** One event for every Home press that reaches ShontiNuvio. */
    val homePresses: Flow<Unit>

    fun setEnabled(on: Boolean)

    /** Asks Android to make ShontiNuvio the Home app (its own dialog, or its settings page). */
    fun chooseHomeApp()

    fun open(app: LauncherApp): Boolean

    fun openAppInfo(app: LauncherApp)

    fun openDeviceSettings()

    fun setPinned(app: LauncherApp, pinned: Boolean)

    fun setHidden(app: LauncherApp, hidden: Boolean)

    suspend fun icon(app: LauncherApp): ImageBitmap?
}
