@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.telegram.TelegramSeriesManager
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramConfig
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.features.telegram.series.TelegramChannel
import com.nuvio.tv.features.telegram.series.TelegramEpisodeParser
import com.nuvio.tv.features.telegram.series.TelegramSeriesDef
import com.nuvio.tv.features.telegram.series.TelegramSeriesIndex
import com.nuvio.tv.features.telegram.series.TelegramSeriesScanner
import com.nuvio.tv.features.telegram.series.TelegramSeriesStore
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: "Series Channels" and "Custom Series" from the viewer's Telegram. A whole channel becomes one series
 * with seasons and episodes, or a channel that uploads several shows is split by keywords. The series show in the
 * home row "טלגרם · ערוצי סדרות" and play from the viewer's own Telegram account. Shown once Telegram is connected.
 */
internal fun LazyListScope.shontiTelegramSeriesItems() {
    if (!TelegramConfig.isConfigured) return
    item(key = "shonti_telegram_series") {
        val authState by TelegramRepository.authState.collectAsState()
        if (authState !is TelegramAuthState.Ready) return@item
        val revision by TelegramSeriesStore.revision.collectAsState()
        val count = remember(revision) { TelegramSeriesStore.series().size }
        var open by remember { mutableStateOf(false) }
        NavigationSettingsItem(
            icon = Icons.Default.VideoLibrary,
            title = stringResource(R.string.shonti_tgseries_title),
            subtitle = if (count == 0) {
                stringResource(R.string.shonti_tgseries_subtitle_empty)
            } else {
                stringResource(R.string.shonti_tgseries_subtitle_count, count)
            },
            onClick = { open = true },
        )
        if (open) ShontiTelegramSeriesDialog(onDismiss = { open = false })
    }
}

private sealed interface SeriesScreen {
    data object List : SeriesScreen
    data class Channels(val custom: Boolean) : SeriesScreen
    data class Form(val channel: TelegramChannel, val custom: Boolean) : SeriesScreen
}

@Composable
internal fun ShontiTelegramSeriesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val manager = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, ShontiTelegramSeriesEntryPoint::class.java)
            .telegramSeriesManager()
    }
    var screen by remember { mutableStateOf<SeriesScreen>(SeriesScreen.List) }
    var notice by remember { mutableStateOf<String?>(null) }
    val title = when (val current = screen) {
        is SeriesScreen.Form -> current.channel.title
        is SeriesScreen.Channels -> stringResource(R.string.shonti_tgseries_pick_channel)
        SeriesScreen.List -> stringResource(R.string.shonti_tgseries_title)
    }
    NuvioDialog(onDismiss = onDismiss, title = title, subtitle = notice, width = 640.dp) {
        when (val current = screen) {
            SeriesScreen.List -> SeriesList(
                manager = manager,
                onAdd = { custom ->
                    notice = null
                    screen = SeriesScreen.Channels(custom)
                },
            )
            is SeriesScreen.Channels -> ChannelPicker(
                onPicked = { channel -> screen = SeriesScreen.Form(channel, current.custom) },
                onBack = { screen = SeriesScreen.List },
            )
            is SeriesScreen.Form -> SeriesForm(
                manager = manager,
                channel = current.channel,
                custom = current.custom,
                onSaved = { message ->
                    notice = message
                    screen = SeriesScreen.List
                },
                onBack = { screen = SeriesScreen.Channels(current.custom) },
            )
        }
    }
}

@Composable
private fun SeriesList(manager: TelegramSeriesManager, onAdd: (custom: Boolean) -> Unit) {
    val revision by TelegramSeriesStore.revision.collectAsState()
    val series = remember(revision) { TelegramSeriesStore.series() }
    var selected by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
    ) {
        item(key = "add_channel") {
            NavigationSettingsItem(
                icon = Icons.Default.Add,
                title = stringResource(R.string.shonti_tgseries_add_channel),
                subtitle = stringResource(R.string.shonti_tgseries_add_channel_description),
                onClick = { onAdd(false) },
            )
        }
        item(key = "add_custom") {
            NavigationSettingsItem(
                icon = Icons.Default.FilterList,
                title = stringResource(R.string.shonti_tgseries_add_custom),
                subtitle = stringResource(R.string.shonti_tgseries_add_custom_description),
                onClick = { onAdd(true) },
            )
        }
        items(series, key = { it.id }) { def ->
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                NavigationSettingsItem(
                    icon = Icons.Default.Tv,
                    title = def.name,
                    subtitle = seriesStatus(def, revision),
                    onClick = { selected = if (selected == def.id) null else def.id },
                )
                if (selected == def.id) {
                    NavigationSettingsItem(
                        icon = Icons.Default.Refresh,
                        title = stringResource(R.string.shonti_tgseries_rescan),
                        subtitle = def.chatTitle,
                        onClick = { manager.rescan(def) },
                    )
                    NavigationSettingsItem(
                        icon = Icons.Default.Delete,
                        title = stringResource(R.string.shonti_tgseries_remove),
                        subtitle = def.keywords.joinToString(", ").ifEmpty { def.chatTitle },
                        onClick = {
                            selected = null
                            manager.remove(def.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun seriesStatus(def: TelegramSeriesDef, revision: Int): String {
    val scanning = TelegramSeriesScanner.isScanning(def.id)
    val index = remember(def.id, revision) { TelegramSeriesStore.index(def.id) }
    val episodes = remember(def.id, revision) { TelegramSeriesStore.episodes(def.id).size }
    val scanningText = stringResource(R.string.shonti_tgseries_series_scanning)
    val scanned = index?.scannedAtMs?.takeIf { it > 0 }
        ?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
    val status = stringResource(R.string.shonti_tgseries_series_status, episodes, scanned ?: scanningText)
    return if (scanning || scanned == null) scanningText else status
}

@Composable
private fun ChannelPicker(onPicked: (TelegramChannel) -> Unit, onBack: () -> Unit) {
    var channels by remember { mutableStateOf<List<TelegramChannel>?>(null) }
    LaunchedEffect(Unit) { channels = runCatching { TelegramSeriesScanner.channels() }.getOrDefault(emptyList()) }
    val list = channels
    when {
        list == null -> InfoText(stringResource(R.string.shonti_tgseries_loading))
        list.isEmpty() -> InfoText(stringResource(R.string.shonti_tgseries_no_channels))
        else -> LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        ) {
            items(list, key = { it.chatId }) { channel ->
                NavigationSettingsItem(
                    icon = if (channel.isChannel) Icons.Default.Tv else Icons.Default.VideoLibrary,
                    title = channel.title,
                    subtitle = "",
                    onClick = { onPicked(channel) },
                )
            }
        }
    }
    DialogButton(stringResource(R.string.shonti_tgseries_back), onBack)
}

@Composable
private fun SeriesForm(
    manager: TelegramSeriesManager,
    channel: TelegramChannel,
    custom: Boolean,
    onSaved: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(if (custom) "" else channel.title) }
    var keywords by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<TelegramSeriesIndex?>(null) }
    var previewFor by remember { mutableStateOf<TelegramSeriesDef?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.shonti_tgseries_failed)
    val saved = stringResource(R.string.shonti_tgseries_saved)

    fun currentDef(): TelegramSeriesDef {
        val words = if (custom) keywords.split(',', '،', ';').map { it.trim() }.filter { it.isNotEmpty() } else emptyList()
        return manager.newDef(channel.chatId, channel.title, name.ifBlank { words.firstOrNull() ?: channel.title }, words)
    }

    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        InfoText(stringResource(R.string.shonti_tgseries_name_label))
        FormField(value = name, onValueChange = { name = it })
        if (custom) {
            InfoText(stringResource(R.string.shonti_tgseries_keywords_label))
            FormField(value = keywords, onValueChange = {
                keywords = it
                preview = null
            })
        }
        when {
            busy -> InfoText(stringResource(R.string.shonti_tgseries_scanning))
            message != null -> InfoText(message.orEmpty())
            preview != null -> PreviewSummary(preview!!)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            DialogButton(stringResource(R.string.shonti_tgseries_preview), enabled = !busy && (!custom || keywords.isNotBlank())) {
                val def = currentDef()
                busy = true
                message = null
                scope.launch {
                    try {
                        preview = manager.preview(def)
                        previewFor = def
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        message = failed
                    } finally {
                        busy = false
                    }
                }
            }
            DialogButton(stringResource(R.string.shonti_tgseries_save), enabled = !busy && (!custom || keywords.isNotBlank())) {
                val def = currentDef()
                val scanned = preview?.takeIf { previewFor?.keywords == def.keywords }
                busy = true
                scope.launch {
                    try {
                        manager.add(def, scanned)
                        onSaved(saved)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        message = failed
                    } finally {
                        busy = false
                    }
                }
            }
            DialogButton(stringResource(R.string.shonti_tgseries_back), enabled = !busy, onClick = onBack)
        }
    }
}

@Composable
private fun PreviewSummary(index: TelegramSeriesIndex) {
    val episodes = remember(index) { TelegramEpisodeParser.episodes(index.files) }
    if (episodes.isEmpty()) {
        InfoText(stringResource(R.string.shonti_tgseries_preview_empty))
        return
    }
    val seasons = episodes.map { it.season }.distinct().size
    InfoText(stringResource(R.string.shonti_tgseries_preview_result, episodes.size, seasons))
    val sample = (episodes.take(4) + episodes.takeLast(2)).distinct()
    sample.forEach { episode ->
        val file = episode.files.first()
        Text(
            text = heEn("ע${episode.season} פ${episode.episode} • ${file.fileName.ifBlank { file.caption.lineSequence().firstOrNull().orEmpty() }.take(70)}", "S${episode.season} E${episode.episode} • ${file.fileName.ifBlank { file.caption.lineSequence().firstOrNull().orEmpty() }.take(70)}"),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
}

@Composable
private fun FormField(value: String, onValueChange: (String) -> Unit) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(color = Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}

@Composable
private fun DialogButton(text: String, onClick: () -> Unit) = DialogButton(text, enabled = true, onClick = onClick)

@Composable
private fun DialogButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary,
        ),
    ) { Text(text) }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface ShontiTelegramSeriesEntryPoint {
    fun telegramSeriesManager(): TelegramSeriesManager
}
