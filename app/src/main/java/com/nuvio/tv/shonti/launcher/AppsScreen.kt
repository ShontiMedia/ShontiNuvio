@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.shonti.launcher

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.theme.NuvioTheme

/** The Apps page's route (side menu entry in launcher mode). */
const val APPS_ROUTE = "shonti_apps"

/**
 * ShontiNuvio launcher mode: every app on the TV in a grid. OK opens an app; holding OK opens a small menu
 * (open, move, hide from the Home row, app info). Two big buttons on top open the TV's settings and inputs.
 */
@Composable
fun AppsScreen(viewModel: InstalledAppsViewModel = hiltViewModel()) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    var actionsFor by remember { mutableStateOf<InstalledApp?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    LaunchedEffect(apps.isNotEmpty()) {
        if (apps.isNotEmpty()) runCatching { first.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
            .padding(top = 28.dp, start = 48.dp, end = 48.dp)
    ) {
        Text(
            text = stringResource(R.string.shonti_launcher_apps_title),
            style = MaterialTheme.typography.headlineMedium,
            color = NuvioTheme.colors.TextPrimary
        )
        Row(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = { viewModel.openTvSettings() }) {
                Text(stringResource(R.string.shonti_launcher_tv_settings))
            }
            Button(onClick = {
                if (!viewModel.openInputs()) {
                    Toast.makeText(context, R.string.shonti_launcher_inputs_missing, Toast.LENGTH_SHORT).show()
                }
            }) {
                Text(stringResource(R.string.shonti_launcher_inputs))
            }
        }
        if (apps.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.shonti_launcher_apps_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(176.dp),
                contentPadding = PaddingValues(top = 18.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(apps, key = { it.packageName }) { app ->
                    val isMoving = moving == app.packageName
                    InstalledAppCard(
                        app = app,
                        loadImage = viewModel::image,
                        onClick = {
                            if (isMoving) moving = null else viewModel.launch(app)
                        },
                        onLongClick = { if (!isMoving) actionsFor = app },
                        moving = isMoving,
                        modifier = Modifier
                            .then(if (apps.firstOrNull()?.packageName == app.packageName) Modifier.focusRequester(first) else Modifier)
                            .then(
                                if (isMoving) Modifier.onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    // Left/Right move the app one place; in Hebrew (RTL) "earlier" is to the right.
                                    val earlier = if (rtl) Key.DirectionRight else Key.DirectionLeft
                                    val later = if (rtl) Key.DirectionLeft else Key.DirectionRight
                                    when (event.key) {
                                        earlier -> { viewModel.move(app, -1); true }
                                        later -> { viewModel.move(app, +1); true }
                                        Key.DirectionUp, Key.DirectionDown -> true
                                        Key.Back -> { moving = null; true }
                                        else -> false
                                    }
                                } else Modifier
                            )
                            .alpha(if (app.hidden) 0.45f else 1f)
                    )
                }
            }
        }
    }

    actionsFor?.let { app ->
        AppActionsDialog(
            app = app,
            onOpen = { viewModel.launch(app) },
            onMove = {
                moving = app.packageName
                Toast.makeText(context, R.string.shonti_launcher_move_hint, Toast.LENGTH_LONG).show()
            },
            onToggleHidden = { viewModel.setHidden(app, !app.hidden) },
            onTogglePinned = {
                if (!viewModel.setPinned(app, !app.pinned)) {
                    Toast.makeText(
                        context,
                        heEn("אפשר להצמיד לתפריט עד ${InstalledAppsRepository.MAX_PINNED} אפליקציות", "Up to ${InstalledAppsRepository.MAX_PINNED} apps can be pinned to the menu"),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onAppInfo = { viewModel.openAppInfo(app) },
            onDismiss = { actionsFor = null }
        )
    }
}

/** One app: its banner (or icon) with the name under it. */
@Composable
fun InstalledAppCard(
    app: InstalledApp,
    loadImage: suspend (InstalledApp) -> Bitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = null,
    showLabel: Boolean = true,
    moving: Boolean = false,
) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, app.packageName) {
        value = loadImage(app)?.asImageBitmap()
    }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier = if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
            shape = CardDefaults.shape(shape),
            colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard),
            border = CardDefaults.border(
                border = if (moving) Border(BorderStroke(4.dp, NuvioTheme.colors.Secondary), shape = shape) else Border.None,
                focusedBorder = Border(
                    BorderStroke(if (moving) 4.dp else 3.dp, if (moving) NuvioTheme.colors.Secondary else NuvioTheme.colors.FocusRing),
                    shape = shape
                )
            ),
            scale = CardDefaults.scale(focusedScale = if (moving) 1.12f else 1.06f)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                image?.let {
                    Image(
                        bitmap = it,
                        contentDescription = app.label,
                        contentScale = if (app.isTvApp) ContentScale.Crop else ContentScale.Fit,
                        modifier = if (app.isTvApp) Modifier.fillMaxSize() else Modifier.padding(10.dp).fillMaxSize()
                    )
                } ?: Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 2,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }
        if (showLabel) Text(
            text = app.label,
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp)
        )
    }
}

@Composable
private fun AppActionsDialog(
    app: InstalledApp,
    onOpen: () -> Unit,
    onMove: () -> Unit,
    onToggleHidden: () -> Unit,
    onTogglePinned: () -> Unit,
    onAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    // The dialog opens on a long press of OK, while OK is still held. Its release then landed on the first
    // button ("Open"), which opened the app at once. So OK/Enter only count after a fresh press here.
    var okArmed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .onPreviewKeyEvent { event ->
                    if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) okArmed = true
                        if (!okArmed) return@onPreviewKeyEvent true
                    }
                    false
                }
                .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(16.dp))
                .padding(24.dp)
                .width(360.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.titleLarge,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Button(onClick = { onDismiss(); onOpen() }, modifier = Modifier.fillMaxWidth().focusRequester(first)) {
                Text(stringResource(R.string.shonti_launcher_app_open))
            }
            Button(onClick = { onDismiss(); onMove() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.shonti_launcher_app_move))
            }
            Button(onClick = { onDismiss(); onToggleHidden() }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        if (app.hidden) R.string.shonti_launcher_app_show_on_home else R.string.shonti_launcher_app_hide_from_home
                    )
                )
            }
            Button(onClick = { onDismiss(); onTogglePinned() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (app.pinned) heEn("הסרה מהתפריט", "Unpin from the menu") else heEn("הצמדה לתפריט", "Pin to the menu"))
            }
            Button(onClick = { onDismiss(); onAppInfo() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.shonti_launcher_app_info))
            }
        }
    }
}
