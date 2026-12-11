@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiDeviceStatus
import com.nuvio.tv.shonti.ShontiStorage
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ShontiNuvio: "Device status" (a live panel) and "Free ShontiNuvio memory" on the Shonti settings page. */
internal fun LazyListScope.shontiDeviceStatusItems() {
    item(key = "shonti_device_status") {
        val context = LocalContext.current
        var show by remember { mutableStateOf(false) }
        SettingsActionRow(
            leadingIcon = Icons.Default.Speed,
            title = stringResource(R.string.shonti_device_status_title),
            subtitle = stringResource(R.string.shonti_device_status_description),
            onClick = { show = true },
        )
        if (show) {
            val sampler = remember { ShontiDeviceStatus.Sampler(context) }
            var snapshot by remember { mutableStateOf<ShontiDeviceStatus.Snapshot?>(null) }
            LaunchedEffect(sampler) {
                while (true) {
                    snapshot = withContext(Dispatchers.Default) { runCatching { sampler.sample() }.getOrNull() }
                    delay(1000L)
                }
            }
            NuvioDialog(
                onDismiss = { show = false },
                title = stringResource(R.string.shonti_device_status_title),
                subtitle = stringResource(R.string.shonti_device_status_note),
                width = 640.dp,
            ) {
                val s = snapshot
                val measuring = stringResource(R.string.shonti_device_status_measuring)
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s == null) {
                        StatusLine(measuring, "")
                    } else {
                        StatusLine(
                            stringResource(R.string.shonti_device_status_ram),
                            stringResource(
                                R.string.shonti_device_status_ram_value,
                                ShontiStorage.formatBytes(s.availRamBytes),
                                ShontiStorage.formatBytes(s.totalRamBytes),
                            ),
                        )
                        if (s.lowMemory) {
                            Text(
                                text = stringResource(R.string.shonti_device_status_ram_low),
                                style = MaterialTheme.typography.bodySmall,
                                color = NuvioTheme.colors.Warning,
                            )
                        }
                        StatusLine(stringResource(R.string.shonti_device_status_app_ram), ShontiStorage.formatBytes(s.appRamBytes))
                        StatusLine(
                            stringResource(R.string.shonti_device_status_app_cpu),
                            s.appCpuPercent?.let {
                                stringResource(
                                    R.string.shonti_device_status_app_cpu_value,
                                    String.format(java.util.Locale.US, "%.0f", it),
                                    s.cores,
                                )
                            } ?: measuring,
                        )
                        StatusLine(
                            stringResource(R.string.shonti_device_status_storage),
                            stringResource(
                                R.string.shonti_device_status_storage_value,
                                ShontiStorage.formatBytes(s.freeStorageBytes),
                                ShontiStorage.formatBytes(s.totalStorageBytes),
                            ),
                        )
                        StatusLine(
                            stringResource(R.string.shonti_device_status_download),
                            s.downloadBytesPerSec?.let { formatSpeed(it) } ?: measuring,
                        )
                    }
                }
            }
        }
    }
    item(key = "shonti_memory_free") {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<Pair<Long, Long>?>(null) }
        val r = result
        SettingsActionRow(
            leadingIcon = Icons.Default.Memory,
            title = stringResource(R.string.shonti_memory_free_title),
            subtitle = when {
                busy -> stringResource(R.string.shonti_device_status_measuring)
                r != null && r.first >= 1024L * 1024L -> stringResource(
                    R.string.shonti_memory_free_done,
                    ShontiStorage.formatBytes(r.first),
                    ShontiStorage.formatBytes(r.second),
                )
                r != null -> stringResource(R.string.shonti_memory_free_nothing, ShontiStorage.formatBytes(r.second))
                else -> stringResource(R.string.shonti_memory_free_description)
            },
            onClick = {
                if (busy) return@SettingsActionRow
                busy = true
                scope.launch {
                    val freed = withContext(Dispatchers.Default) {
                        runCatching { ShontiDeviceStatus.freeAppMemory(context) }.getOrDefault(0L)
                    }
                    val now = withContext(Dispatchers.Default) {
                        runCatching { ShontiDeviceStatus.Sampler(context).sample().appRamBytes }.getOrDefault(0L)
                    }
                    result = freed to now
                    busy = false
                }
            },
        )
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextPrimary)
        Text(text = value, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
    }
}

private fun formatSpeed(bytesPerSec: Long): String {
    val mbit = bytesPerSec * 8.0 / 1_000_000.0
    val text = if (mbit >= 10) String.format(java.util.Locale.US, "%.0f Mbps", mbit)
    else String.format(java.util.Locale.US, "%.1f Mbps", mbit)
    return "\u2066$text\u2069"
}
