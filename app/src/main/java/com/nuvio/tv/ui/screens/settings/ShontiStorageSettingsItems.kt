@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiStorage
import kotlinx.coroutines.launch

/** ShontiNuvio: how much the app keeps on the TV, and a "clear cache" that does not sign anyone out. */
internal fun LazyListScope.shontiStorageSettingsItems() {
    item(key = "shonti_storage_clear") {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var usage by remember { mutableStateOf<ShontiStorage.Usage?>(null) }
        var busy by remember { mutableStateOf(false) }
        var freed by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(Unit) { usage = runCatching { ShontiStorage.usage(context) }.getOrNull() }

        val current = usage
        val subtitle = when {
            busy -> stringResource(R.string.shonti_storage_clearing)
            freed != null && current != null -> stringResource(
                R.string.shonti_storage_freed,
                ShontiStorage.formatBytes(freed!!),
                ShontiStorage.formatBytes(current.dataBytes + current.cacheBytes),
            )
            current != null -> stringResource(
                R.string.shonti_storage_usage,
                ShontiStorage.formatBytes(current.dataBytes),
                ShontiStorage.formatBytes(current.cacheBytes),
            )
            else -> stringResource(R.string.shonti_storage_description)
        }
        SettingsActionRow(
            leadingIcon = Icons.Default.CleaningServices,
            title = stringResource(R.string.shonti_storage_title),
            subtitle = subtitle,
            onClick = {
                if (busy) return@SettingsActionRow
                busy = true
                scope.launch {
                    val bytes = runCatching { ShontiStorage.clear(context) }.getOrDefault(0L)
                    usage = runCatching { ShontiStorage.usage(context) }.getOrNull()
                    freed = bytes
                    busy = false
                }
            },
        )
    }
}

/** ShontiNuvio: the storage breakdown, folder by folder, to photograph and send us. */
internal fun LazyListScope.shontiStorageBreakdownItems() {
    item(key = "shonti_storage_breakdown") {
        val context = LocalContext.current
        var show by remember { mutableStateOf(false) }
        SettingsActionRow(
            leadingIcon = Icons.Default.Storage,
            title = stringResource(R.string.shonti_storage_breakdown_title),
            subtitle = stringResource(R.string.shonti_storage_breakdown_description),
            onClick = { show = true },
        )
        if (show) {
            var entries by remember { mutableStateOf<List<ShontiStorage.Entry>?>(null) }
            var usage by remember { mutableStateOf<ShontiStorage.Usage?>(null) }
            LaunchedEffect(Unit) {
                usage = runCatching { ShontiStorage.usage(context) }.getOrNull()
                entries = runCatching { ShontiStorage.breakdown(context) }.getOrDefault(emptyList())
            }
            val total = usage
            NuvioDialog(
                onDismiss = { show = false },
                title = stringResource(R.string.shonti_storage_breakdown_title),
                subtitle = total?.let {
                    stringResource(
                        R.string.shonti_storage_usage,
                        ShontiStorage.formatBytes(it.dataBytes),
                        ShontiStorage.formatBytes(it.cacheBytes),
                    )
                },
                width = 640.dp,
            ) {
                val list = entries
                if (list == null) {
                    Text(
                        text = stringResource(R.string.shonti_storage_clearing_scan),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                    )
                } else {
                    // Not scrollable on a remote, so it shows the biggest folders only.
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        list.forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NuvioTheme.colors.TextPrimary,
                                )
                                Text(
                                    text = ShontiStorage.formatBytes(entry.bytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NuvioTheme.colors.TextSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
