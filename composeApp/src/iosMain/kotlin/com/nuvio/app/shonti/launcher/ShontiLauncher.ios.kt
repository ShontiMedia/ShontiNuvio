package com.nuvio.app.shonti.launcher

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** iOS cannot replace the home screen: nothing here is ever shown. */
internal actual object ShontiLauncher {
    actual val isSupported: Boolean = false
    actual val enabled: StateFlow<Boolean> = MutableStateFlow(false)
    actual val isDefaultHome: StateFlow<Boolean> = MutableStateFlow(false)
    actual val apps: StateFlow<List<LauncherApp>> = MutableStateFlow(emptyList())
    actual val homePresses: Flow<Unit> = emptyFlow()
    actual fun setEnabled(on: Boolean) = Unit
    actual fun chooseHomeApp() = Unit
    actual fun open(app: LauncherApp): Boolean = false
    actual fun openAppInfo(app: LauncherApp) = Unit
    actual fun openDeviceSettings() = Unit
    actual fun setPinned(app: LauncherApp, pinned: Boolean) = Unit
    actual fun setHidden(app: LauncherApp, hidden: Boolean) = Unit
    actual suspend fun icon(app: LauncherApp): ImageBitmap? = null
}
