package com.nuvio.tv.shonti.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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

/** Launcher mode is on and the user did not turn the Apps row off. */
@Composable
fun rememberLauncherAppsRowVisible(): Boolean {
    val context = LocalContext.current
    val enabled by ShontiLauncher.enabledFlow(context).collectAsState()
    val appsRow by ShontiLauncher.appsRowFlow(context).collectAsState()
    return enabled == true && appsRow != false
}

/**
 * ShontiNuvio launcher mode: "My apps" on the Home screen. OK opens an app; the full list (and moving or hiding apps)
 * is on the Apps page in the side menu.
 */
@Composable
fun LauncherAppsRow(
    modifier: Modifier = Modifier,
    startPadding: androidx.compose.ui.unit.Dp = 52.dp,
    viewModel: InstalledAppsViewModel = hiltViewModel(),
) {
    val apps by viewModel.homeApps.collectAsStateWithLifecycle()
    if (apps.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.shonti_launcher_apps_row_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(start = startPadding, bottom = 14.dp)
        )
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
