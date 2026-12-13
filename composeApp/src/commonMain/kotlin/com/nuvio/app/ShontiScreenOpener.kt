package com.nuvio.app

import androidx.compose.runtime.compositionLocalOf
import com.nuvio.app.navigation.AppRoute

/**
 * ShontiNuvio: opens a Shonti screen (music, Telegram) on the navigation stack of the
 * screen that asked for it. On iPhone every tab has its own stack, so a request handled
 * by the Home tab would open the screen behind the Live TV tab, where nobody sees it.
 */
val LocalShontiScreenOpener = compositionLocalOf<((AppRoute) -> Unit)?> { null }
