package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * Runs [scrollToTop] each time [trigger] goes up while the page is on screen (OK on the Home tab while on Home).
 * The value the page opens with was handled before it left: acting on it again on every return would scroll the
 * card the viewer came back to off the screen, and the focus with it.
 */
@Composable
internal fun ScrollToTopEffect(trigger: Int, scrollToTop: suspend () -> Unit) {
    val openedWith = remember { trigger }
    val currentScrollToTop = rememberUpdatedState(scrollToTop)
    LaunchedEffect(trigger) {
        if (trigger != openedWith) currentScrollToTop.value()
    }
}
