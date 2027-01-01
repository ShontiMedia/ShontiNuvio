package com.nuvio.tv.shonti.launcher

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/** The Apps row's key in the Home pages' lazy lists. */
const val LAUNCHER_APPS_ROW_KEY = "shonti_launcher_apps_row"

/** Launcher mode is on and the user did not turn the Apps row off. */
@Composable
fun rememberLauncherAppsRowVisible(): Boolean {
    val context = LocalContext.current
    val enabled by ShontiLauncher.enabledFlow(context).collectAsState()
    val appsRow by ShontiLauncher.appsRowFlow(context).collectAsState()
    return enabled == true && appsRow != false
}

/** [rememberLauncherAppsRowVisible], and there are apps to show: an empty row between two others is a gap. */
@Composable
fun rememberLauncherAppsRowFilled(): Boolean {
    if (!rememberLauncherAppsRowVisible()) return false
    val viewModel: InstalledAppsViewModel = hiltViewModel()
    val apps by viewModel.homeApps.collectAsStateWithLifecycle()
    return apps.isNotEmpty()
}

/**
 * Where "My apps" sits in a list of Home rows: [slot] rows come before it, the others after it. Null means it is
 * not shown. Everything that reads the lazy list's indices goes through here, as they count "My apps" too.
 */
internal data class LauncherAppsSlot(val slot: Int?) {
    /** The row at this place of the lazy list; null for "My apps" itself. */
    fun rowIndexAt(lazyIndex: Int): Int? = when {
        slot == null || lazyIndex < slot -> lazyIndex
        lazyIndex == slot -> null
        else -> lazyIndex - 1
    }

    /** The place of this row in the lazy list. */
    fun lazyIndexOf(rowIndex: Int): Int = if (slot == null || rowIndex < slot) rowIndex else rowIndex + 1
}

/**
 * ShontiNuvio launcher mode: "My apps" on the Home screen. OK opens an app; the full list (and moving or hiding apps)
 * is on the Apps page in the side menu.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LauncherAppsRow(
    modifier: Modifier = Modifier,
    startPadding: androidx.compose.ui.unit.Dp = 52.dp,
    onFocused: () -> Unit = {},
    viewModel: InstalledAppsViewModel = hiltViewModel(),
) {
    val apps by viewModel.homeApps.collectAsStateWithLifecycle()
    if (apps.isEmpty()) return
    // Home pages turn focus' bring-into-view off (they move rows themselves), and the row inherits that, so on its
    // own it never scrolled: focus walked off the screen. The row brings the focused app into view itself.
    val edgePx = with(LocalDensity.current) { startPadding.toPx() }
    val rowSpec = remember(edgePx) { keepInViewSpec(edgePx) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.hasFocus) onFocused() }
    ) {
        Text(
            text = stringResource(R.string.shonti_launcher_apps_row_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(start = startPadding, bottom = 14.dp)
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = startPadding),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(apps, key = { it.packageName }) { app ->
                    InstalledAppCard(
                        app = app,
                        loadImage = viewModel::image,
                        onClick = { viewModel.launch(app) },
                        onLongClick = { viewModel.openAppInfo(app) },
                        width = 200.dp,
                    )
                }
            }
        }
    }
}

/**
 * Scrolls only when the focused app is not fully on screen, and then just far enough to show it [edgePx] from the
 * edge (the page's side margin): the row stays still while focus moves across what is already visible.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun keepInViewSpec(edgePx: Float): BringIntoViewSpec =
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    object : BringIntoViewSpec {
        override val scrollAnimationSpec: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 700f)

        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            if (containerSize <= 0f || size <= 0f) return 0f
            val edge = edgePx.coerceAtMost((containerSize - size) / 2f).coerceAtLeast(0f)
            val leading = offset
            val trailing = offset + size
            return when {
                leading < edge -> leading - edge
                trailing > containerSize - edge -> trailing - (containerSize - edge)
                else -> 0f
            }
        }
    }
