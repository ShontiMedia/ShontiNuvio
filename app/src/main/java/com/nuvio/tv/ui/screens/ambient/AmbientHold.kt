package com.nuvio.tv.ui.screens.ambient

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay

/**
 * ShontiNuvio: for a window that waits for something done on a phone (a sign-in code, a QR). Nobody touches the
 * remote meanwhile, and the ambient slideshow closes every dialog when it starts, which also ended the sign-in.
 * While this is on screen the slideshow and the TV's own screensaver stay away, for at most [MAX_HOLD_MS].
 */
@Composable
fun AmbientHold() {
    val controller = LocalAmbientIdleController.current
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    LaunchedEffect(controller, view) {
        repeat((MAX_HOLD_MS / STEP_MS).toInt()) {
            controller?.onInteraction()
            delay(STEP_MS)
        }
        view.keepScreenOn = false
    }
}

private const val STEP_MS = 20_000L

/** As long as Google's sign-in code is valid; after that an abandoned window may go to the slideshow. */
private const val MAX_HOLD_MS = 30L * 60 * 1000
