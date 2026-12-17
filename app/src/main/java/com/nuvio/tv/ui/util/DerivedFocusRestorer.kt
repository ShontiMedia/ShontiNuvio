package com.nuvio.tv.ui.util

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer

/**
 * Shonti: [focusRestorer] with a fallback that reads layout state (e.g. `listState.layoutInfo`).
 *
 * This Compose version evaluates the `focusRestorer { }` lambda during composition. A lambda that reads
 * `layoutInfo` then recomposes the row on every measure, and every recomposition measures again: an endless
 * loop that redrew Home ~60 times a second while nothing moved (TV98 / living-room profiling, 2026-12-17).
 * Here the fallback is computed in a derivedStateOf, so the row only recomposes when the chosen target changes.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.derivedFocusRestorer(fallback: () -> FocusRequester): Modifier = composed {
    val latest = rememberUpdatedState(fallback)
    val target = remember { derivedStateOf { latest.value() } }
    focusRestorer { target.value }
}
