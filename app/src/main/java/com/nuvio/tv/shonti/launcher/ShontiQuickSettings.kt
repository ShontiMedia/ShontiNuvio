@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.shonti.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.navigation.Screen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ShontiNuvio launcher mode: the TV's settings most often needed, one press from Home. Each tile opens the TV's own
 * page. Adapted from NuvioTVLauncher's HomeQuickSettings (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0).
 */
@Composable
internal fun ShontiQuickSettingsDialog(onOpenRoute: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val opener = remember(context) { TvSettingsOpener(context) }
    val first = remember { FocusRequester() }
    fun page(action: String, names: List<String> = emptyList(), namedFirst: Boolean = false) {
        onDismiss()
        opener.open(action, names, namedFirst)
    }
    val tiles = listOf(
        Tile(Icons.Default.Wifi, heEn("רשת ו-Wi-Fi", "Network & Wi-Fi")) { page(Settings.ACTION_WIFI_SETTINGS) },
        Tile(Icons.Default.Bluetooth, heEn("Bluetooth ושלטים", "Bluetooth & remotes")) { page(Settings.ACTION_BLUETOOTH_SETTINGS, BLUETOOTH_PAGES) },
        Tile(Icons.Default.VolumeUp, heEn("יציאת הקול", "Sound output")) {
            onDismiss()
            if (!opener.openSoundPicker()) opener.open(Settings.ACTION_SOUND_SETTINGS, SOUND_PAGES, namedFirst = true)
        },
        Tile(Icons.Default.Tv, heEn("תצוגה", "Display")) { page(Settings.ACTION_DISPLAY_SETTINGS, DISPLAY_PAGES) },
        Tile(Icons.Default.Input, heEn("כניסות (HDMI)", "Inputs (HDMI)")) {
            onDismiss()
            val opened = runCatching {
                context.startActivity(Intent("com.android.tv.action.VIEW_INPUTS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (!opened) Toast.makeText(context, com.nuvio.tv.R.string.shonti_launcher_inputs_missing, Toast.LENGTH_SHORT).show()
        },
        Tile(Icons.Default.Accessibility, heEn("נגישות", "Accessibility")) { page(Settings.ACTION_ACCESSIBILITY_SETTINGS, ACCESSIBILITY_PAGES) },
        Tile(Icons.Default.Settings, heEn("כל הגדרות הטלוויזיה", "All TV settings")) { page(Settings.ACTION_SETTINGS) },
        Tile(Icons.Default.Apps, heEn("אפליקציות", "Apps")) { onOpenRoute(APPS_ROUTE) },
        Tile(Icons.Default.Home, heEn("הגדרות שונטי", "Shonti settings")) { onOpenRoute(Screen.Settings.route) },
    )
    NuvioDialog(onDismiss = onDismiss, title = heEn("הגדרות מהירות", "Quick settings"), contentSpacing = 10.dp) {
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        tiles.chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEachIndexed { col, tile ->
                    TileCard(tile, Modifier.weight(1f).then(if (row == 0 && col == 0) Modifier.focusRequester(first) else Modifier))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private class Tile(val icon: ImageVector, val label: String, val onClick: () -> Unit)

@Composable
private fun TileCard(tile: Tile, modifier: Modifier) {
    Card(
        onClick = tile.onClick,
        modifier = modifier,
        shape = CardDefaults.shape(RoundedCornerShape(14.dp)),
        colors = CardDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.10f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0E2433),
        ),
        border = CardDefaults.border(focusedBorder = Border.None),
        scale = CardDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(tile.icon, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(20.dp))
            Text(tile.label, style = MaterialTheme.typography.titleSmall, color = LocalContentColor.current, maxLines = 1)
        }
    }
}

/**
 * Opens a page of the TV's own settings. Android TV has no public page for some of these and boxes name theirs
 * differently (Shield's "Remotes & accessories", Fire TV's "Controllers & Bluetooth"), and some list a page that
 * closes at once. So the ways to a page are tried in order until one stays open; the last is the main Settings page.
 */
private class TvSettingsOpener(private val context: Context) {
    private val pm: PackageManager get() = context.packageManager
    private val main = pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo
    private val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? ComponentActivity }

    fun open(action: String, pageNames: List<String>, namedFirst: Boolean) {
        val named = { pageByName(pageNames)?.let { start(it) } == true }
        val standard = listOf(TV_SETTINGS, null).map { pkg -> { start(Intent(action).setPackage(pkg), action == Settings.ACTION_SETTINGS) } }
        val mainPage = listOf(TV_SETTINGS, null).map { pkg -> { start(Intent(Settings.ACTION_SETTINGS).setPackage(pkg), mainIsFine = true) } }
        startFirstThatStays(if (namedFirst) listOf(named) + standard + mainPage else standard + listOf(named) + mainPage)
    }

    /** Android TV's own picker (speakers, HDMI, Bluetooth headphones), Android 12+. */
    fun openSoundPicker(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        start(Intent().setClassName("com.android.systemui", "com.android.systemui.media.dialog.tv.TvMediaOutputDialogActivity"))

    private fun start(intent: Intent, mainIsFine: Boolean = false): Boolean = try {
        // Nothing, Android's "can't find an app" box, a stand-in that closes at once, or a page known not to open.
        val target = pm.resolveActivity(intent, 0)?.activityInfo
        if (target == null || target.name.endsWith("ResolverActivity") || target.packageName == STUBS ||
            target.name in dead || (!mainIsFine && target.name == main?.name)
        ) false
        else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            last = target.name
            true
        }
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    /** Opening a page pauses us; if that never happens, or we're back within a second, it didn't open: next way. */
    private fun startFirstThatStays(attempts: List<() -> Boolean>, from: Int = 0) {
        var i = from
        while (i < attempts.size && !attempts[i]()) i++
        if (i >= attempts.size) {
            Toast.makeText(context, heEn("העמוד הזה לא נמצא בטלוויזיה הזו", "This TV doesn't have that page"), Toast.LENGTH_SHORT).show()
            return
        }
        val page = last
        if (activity == null || i == attempts.lastIndex) return
        activity.lifecycleScope.launch {
            val state = activity.lifecycle.currentStateFlow
            val left = withTimeoutOrNull(1_000) { state.first { !it.isAtLeast(Lifecycle.State.RESUMED) } } != null
            val back = left && withTimeoutOrNull(1_000) { state.first { it.isAtLeast(Lifecycle.State.RESUMED) } } != null
            if (left && !back) {
                page?.let { good += it }
                return@launch
            }
            if (page == null || page in good || page == main?.name) return@launch
            dead += page
            startFirstThatStays(attempts, i + 1)
        }
    }

    private fun pageByName(names: List<String>): Intent? = runCatching {
        if (names.isEmpty()) return@runCatching null
        val pages = (listOfNotNull(main?.packageName) + SETTINGS_APPS).distinct().flatMap { pkg ->
            runCatching { pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities?.toList() }.getOrNull().orEmpty()
        }.filter { p -> p.exported && p.permission == null && NOT_A_MENU.none { p.name.substringAfterLast('.').contains(it, ignoreCase = true) } }
        names.firstNotNullOfOrNull { name -> pages.firstOrNull { it.name.substringAfterLast('.').contains(name, ignoreCase = true) } }
            ?.let { Intent().setClassName(it.packageName, it.name) }
    }.getOrNull()

    private companion object {
        const val TV_SETTINGS = "com.android.tv.settings"
        const val STUBS = "com.google.android.tv.frameworkpackagestubs"
        val SETTINGS_APPS = listOf(TV_SETTINGS, "com.amazon.tv.settings.v2", "com.amazon.tv.settings")
        // Pages that need something passed in, or are a pop-up step rather than a menu.
        val NOT_A_MENU = listOf("Pair", "Dialog", "Request", "Receiver", "Confirm", "Add", "Rename", "Picker")
        /** Pages that didn't stay open on this TV (skipped until the app restarts), and ones that did. */
        val dead = mutableSetOf<String>()
        val good = mutableSetOf<String>()
        var last: String? = null
    }
}

private val BLUETOOTH_PAGES = listOf("Accessories", "ConnectedDevices", "BluetoothSettings", "Bluetooth", "Controllers", "Remotes")
private val DISPLAY_PAGES = listOf("DisplaySound", "DisplaySettings", "Display")
private val ACCESSIBILITY_PAGES = listOf("AccessibilitySettings", "Accessibility")
private val SOUND_PAGES = listOf("DisplaySound", "SoundSettings", "SoundActivity", "AudioSettings", "Sound", "Audio")
