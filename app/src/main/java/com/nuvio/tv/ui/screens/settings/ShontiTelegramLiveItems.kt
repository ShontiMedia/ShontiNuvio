@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramConfig
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.features.telegram.live.TelegramLive
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * ShontiNuvio: live broadcasts of the viewer's Telegram channels in Live TV ("טלגרם לייב"). On by default once
 * Telegram is connected; channels broadcasting now are added by themselves, and channels can be pinned so they
 * stay listed while off air. Shown once Telegram is connected.
 */
internal fun LazyListScope.shontiTelegramLiveItems() {
    if (!TelegramConfig.isConfigured) return
    item(key = "shonti_telegram_live") {
        val authState by TelegramRepository.authState.collectAsState()
        if (authState !is TelegramAuthState.Ready) return@item
        val revision by TelegramLive.revision.collectAsState()
        val enabled = remember(revision) { TelegramLive.enabled }
        val auto = remember(revision) { TelegramLive.autoLive }
        val pickedCount = remember(revision) { TelegramLive.picked().size }
        var open by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            ToggleSettingsItem(
                icon = Icons.Default.LiveTv,
                title = stringResource(R.string.shonti_tglive_title),
                subtitle = stringResource(R.string.shonti_tglive_subtitle),
                isChecked = enabled,
                onCheckedChange = { TelegramLive.enabled = it },
            )
            if (enabled) {
                ToggleSettingsItem(
                    icon = Icons.Default.AutoAwesome,
                    title = stringResource(R.string.shonti_tglive_auto_title),
                    subtitle = stringResource(R.string.shonti_tglive_auto_subtitle),
                    isChecked = auto,
                    onCheckedChange = { TelegramLive.autoLive = it },
                )
                NavigationSettingsItem(
                    icon = Icons.Default.Sensors,
                    title = stringResource(R.string.shonti_tglive_pick_title),
                    subtitle = if (pickedCount == 0) {
                        stringResource(R.string.shonti_tglive_pick_subtitle_empty)
                    } else {
                        stringResource(R.string.shonti_tglive_pick_subtitle_count, pickedCount)
                    },
                    onClick = { open = true },
                )
            }
        }
        if (open) TelegramLiveChannelsDialog(onDismiss = { open = false })
    }
}

@Composable
private fun TelegramLiveChannelsDialog(onDismiss: () -> Unit) {
    var channels by remember { mutableStateOf<List<TelegramLive.Channel>?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        channels = null
        channels = runCatching { TelegramLive.channels() }.getOrDefault(emptyList())
    }
    val revision by TelegramLive.revision.collectAsState()
    val picked = remember(revision) { TelegramLive.picked() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.shonti_tglive_pick_title),
        subtitle = stringResource(R.string.shonti_tglive_pick_instruction),
        width = 640.dp,
    ) {
        val list = channels
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            when {
                list == null -> LiveInfo(stringResource(R.string.shonti_tgseries_loading))
                list.isEmpty() -> LiveInfo(stringResource(R.string.shonti_tgseries_no_channels))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                ) {
                    items(list, key = { it.chatId }) { channel ->
                        val state = when (channel.state) {
                            TelegramLive.State.Live -> stringResource(R.string.shonti_tglive_state_live)
                            TelegramLive.State.Scheduled -> stringResource(R.string.shonti_tglive_state_scheduled)
                            TelegramLive.State.Unsupported -> stringResource(R.string.shonti_tglive_state_unsupported)
                            TelegramLive.State.Offline -> stringResource(R.string.shonti_tglive_state_offline)
                        }
                        ToggleSettingsItem(
                            icon = if (channel.state == TelegramLive.State.Live) Icons.Default.Sensors else Icons.Default.LiveTv,
                            title = channel.title,
                            subtitle = state,
                            isChecked = channel.chatId in picked,
                            onCheckedChange = { TelegramLive.setPicked(channel.chatId, it) },
                        )
                    }
                }
            }
            Button(
                onClick = { reload++ },
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                ),
            ) { Text(stringResource(R.string.shonti_tglive_refresh)) }
        }
    }
}

@Composable
private fun LiveInfo(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
}
