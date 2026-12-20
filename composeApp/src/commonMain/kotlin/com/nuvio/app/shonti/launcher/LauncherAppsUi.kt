package com.nuvio.app.shonti.launcher

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.shonti.heEn
import kotlin.math.max

internal const val LAUNCHER_APPS_ROW_KEY = "shonti_launcher_apps"

private val TileWidth = 96.dp
private val IconSize = 60.dp

/** The apps row on Home. Shown only while ShontiNuvio is the home screen. */
@Composable
internal fun LauncherAppsRow(startPadding: Dp, onOpenAllApps: () -> Unit) {
    val apps by ShontiLauncher.apps.collectAsState()
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)) {
        Text(
            text = heEn("האפליקציות שלי", "My apps"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = startPadding, vertical = 8.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = startPadding)) {
            item(key = "all_apps") {
                ActionTile(Icons.Rounded.Apps, heEn("כל האפליקציות", "All apps"), onOpenAllApps)
            }
            items(apps.filterNot { it.hidden }, key = { it.packageName }) { app -> AppTile(app) }
        }
    }
}

/** Every app on the tablet, also the ones hidden from the Home row. */
@Composable
internal fun LauncherAppsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val apps by ShontiLauncher.apps.collectAsState()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = max(3, ((maxWidth - 32.dp) / (TileWidth + 16.dp)).toInt())
        val rows = remember(apps, columns) { apps.chunked(columns) }
        NuvioScreen(modifier = Modifier.fillMaxSize()) {
            stickyHeader(key = "launcher_apps_header") {
                NuvioScreenHeader(title = heEn("כל האפליקציות", "All apps"), onBack = onBack) {
                    NuvioIconActionButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = heEn("הגדרות הטאבלט", "Tablet settings"),
                        onClick = { ShontiLauncher.openDeviceSettings() },
                    )
                }
            }
            item(key = "launcher_apps_hint") {
                Text(
                    text = heEn(
                        "לחיצה ארוכה על אפליקציה: הצמדה להתחלה, הסתרה מדף הבית או פרטי האפליקציה.",
                        "Press and hold an app to pin it first, hide it from Home or open its details.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(rows, key = { row -> row.first().packageName }) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    row.forEach { app ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { AppTile(app) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(app: LauncherApp) {
    var menuOpen by remember { mutableStateOf(false) }
    val icon by produceState<ImageBitmap?>(initialValue = null, app.packageName) { value = ShontiLauncher.icon(app) }
    Box {
        Column(
            modifier = Modifier
                .width(TileWidth)
                .clip(RoundedCornerShape(16.dp))
                .combinedClickable(onClick = { ShontiLauncher.open(app) }, onLongClick = { menuOpen = true })
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .alpha(if (app.hidden) 0.45f else 1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(IconSize))
            } else {
                Box(
                    Modifier.size(IconSize).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
            TileLabel(app.label)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            MenuItem(if (app.pinned) heEn("ביטול הצמדה", "Unpin") else heEn("הצמדה להתחלה", "Pin first")) {
                menuOpen = false
                ShontiLauncher.setPinned(app, !app.pinned)
            }
            MenuItem(if (app.hidden) heEn("הצגה בדף הבית", "Show on Home") else heEn("הסתרה מדף הבית", "Hide from Home")) {
                menuOpen = false
                ShontiLauncher.setHidden(app, !app.hidden)
            }
            MenuItem(heEn("פרטי האפליקציה", "App details")) {
                menuOpen = false
                ShontiLauncher.openAppInfo(app)
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(TileWidth)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(IconSize).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(32.dp))
        }
        TileLabel(label)
    }
}

@Composable
private fun TileLabel(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
