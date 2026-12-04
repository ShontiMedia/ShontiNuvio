@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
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
