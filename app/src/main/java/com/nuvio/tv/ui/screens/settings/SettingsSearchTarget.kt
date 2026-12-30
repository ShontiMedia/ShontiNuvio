package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import kotlinx.coroutines.delay

/** The row a search result leads to, by the texts on screen. A null [row] only opens the page. */
internal data class SettingsSearchHit(val row: String?, val section: String?)

/**
 * Leads from a search result to its row. The pages are lazy lists with closed groups, so the row usually does not
 * exist yet: the group named [SettingsSearchHit.section] opens itself, the list scrolls on until the row appears,
 * and the row takes focus.
 */
@Stable
internal class SettingsSearchTarget {
    var pending by mutableStateOf<SettingsSearchHit?>(null)
        private set

    /** Focus moves only once the page has settled, or the rail would take it back. */
    var settled by mutableStateOf(false)
        private set

    /** Counts the searches that ended without a row, for the page to take focus itself. */
    var misses by mutableIntStateOf(0)
        private set

    fun open(hit: SettingsSearchHit) {
        settled = false
        pending = hit
    }

    fun settle() {
        settled = true
    }

    fun reached() {
        pending = null
    }

    /** The row is hidden or switched off: stop on the title of its group, and if that is not there either, end. */
    fun notFound() {
        val hit = pending ?: return
        if (hit.section != null && hit.row != hit.section) {
            pending = SettingsSearchHit(row = hit.section, section = null)
        } else {
            cancel()
        }
    }

    fun cancel() {
        if (pending == null) return
        pending = null
        misses++
    }

    /** [section] is the group the row is in, or null when the page doesn't say. */
    fun wants(title: String, section: String?): Boolean {
        val hit = pending ?: return false
        val row = hit.row ?: return false
        if (hit.section != null && section != null && section != hit.section) return false
        // Some rows show their value in the title: "Audio sampling: low".
        return title == row || title.startsWith("$row: ")
    }
}

internal val LocalSettingsSearchTarget = staticCompositionLocalOf<SettingsSearchTarget?> { null }

/** Title of the open group around a row, for titles that appear in more than one group. */
internal val LocalSettingsSearchSection = compositionLocalOf<String?> { null }

private const val ROW_FOCUS_FRAMES = 12
private const val FRAMES_PER_SCROLL = 4
private const val SCROLL_STEP = 0.7f
/** Groups that open and lists that load add rows after the end was reached. */
private const val END_CHECKS = 4
private const val END_CHECK_MS = 150L

@Composable
internal fun Modifier.settingsSearchRow(title: String): Modifier {
    val target = LocalSettingsSearchTarget.current ?: return this
    val section = LocalSettingsSearchSection.current
    val requester = remember { FocusRequester() }
    // The list composes rows ahead of the scroll. Such a row accepts focus while it is not on screen, and the
    // search would end there with nothing highlighted.
    var placed by remember { mutableStateOf(false) }
    // A switched off row can't be focused. The search still leads to it, so its text says why it is off.
    var opened by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    val wanted = placed && target.settled && target.wants(title, section)
    LaunchedEffect(wanted) {
        if (!wanted) return@LaunchedEffect
        opened = true
        repeat(ROW_FOCUS_FRAMES) {
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) {
                target.reached()
                return@LaunchedEffect
            }
            withFrameNanos { }
        }
        opened = false
    }
    return this
        .onPlaced { placed = true }
        .focusRequester(requester)
        .onFocusChanged { state ->
            if (hadFocus && !state.hasFocus) opened = false
            hadFocus = state.hasFocus
        }
        .focusProperties { if (opened) canFocus = true }
}

/** Opens a closed group when the search is after something inside it. */
@Composable
internal fun SettingsSearchOpensGroup(title: String, open: Boolean, onToggle: () -> Unit) {
    val target = LocalSettingsSearchTarget.current ?: return
    if (!open && target.pending?.section == title) {
        LaunchedEffect(Unit) { onToggle() }
    }
}

/** Scrolls a page from its top until the row the search is after appears. */
@Composable
internal fun SettingsSearchScroll(state: ScrollableState) {
    val target = LocalSettingsSearchTarget.current ?: return
    val hit = target.pending ?: return
    if (!target.settled || hit.row == null) return
    LaunchedEffect(hit, state) {
        // Other pages compose all their rows at once, so there is nothing to look for.
        val list = state as? LazyListState
        list?.scrollToItem(0)
        var checksLeft = END_CHECKS
        while (checksLeft > 0) {
            repeat(FRAMES_PER_SCROLL) { withFrameNanos { } }
            // The row took focus and this effect is about to end: one more step would scroll it away.
            if (target.pending != hit) return@LaunchedEffect
            val step = (list?.layoutInfo?.viewportSize?.height ?: 0) * SCROLL_STEP
            val moved = if (list != null && step > 0f) list.scrollBy(step) else 0f
            if (moved == 0f) {
                checksLeft--
                delay(END_CHECK_MS)
            }
        }
        // The page takes focus on its first row, which a list left at its end no longer holds.
        list?.scrollToItem(0)
        target.notFound()
    }
}
