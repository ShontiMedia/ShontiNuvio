@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.telegram

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramConfig
import com.nuvio.tv.features.telegram.TelegramHub
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.features.telegram.live.TelegramLive
import com.nuvio.tv.features.telegram.live.TelegramLiveServer
import com.nuvio.tv.features.telegram.series.TelegramSeriesDef
import com.nuvio.tv.features.telegram.series.TelegramSeriesStore
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.settings.ShontiTelegramDialog
import com.nuvio.tv.ui.screens.settings.ShontiTelegramSeriesDialog
import com.nuvio.tv.ui.screens.settings.ShontiTelegramSeriesEntryPoint
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.tv.shonti.heEn

/** The Telegram screen's route (side menu entry, shown once Telegram is connected). */
const val TELEGRAM_HUB_ROUTE = "shonti_telegram"

private val TelegramBlue = Color(0xFF229ED9)
private val LiveRed = Color(0xFFEF4444)

private enum class HubTab(val label: Int) {
    All(R.string.tghub_tab_all),
    Live(R.string.tghub_tab_live),
    Series(R.string.tghub_tab_series),
    Channels(R.string.tghub_tab_channels),
    Search(R.string.tghub_tab_search),
}

/**
 * ShontiNuvio: everything from the viewer's Telegram in one place. Live broadcasts of their channels (play here or
 * pin to Live TV), their Telegram series (opens the series page with seasons and episodes), their channels with
 * unread counts (OK lists the channel's videos) and a search of video posts across all their chats.
 */
@Composable
fun TelegramHubScreen(onNavigate: (String) -> Unit) {
    val authState by TelegramRepository.authState.collectAsState()
    val ready = authState as? TelegramAuthState.Ready
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
    ) {
        if (ready == null) ConnectPrompt(authState) else Hub(ready, onNavigate)
    }
}

@Composable
private fun ConnectPrompt(authState: TelegramAuthState) {
    var open by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { focus.requestFocus() } }
    Column(
        modifier = Modifier.fillMaxSize().padding(48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("✈️", fontSize = 64.sp)
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.tghub_connect_title),
            style = MaterialTheme.typography.headlineMedium,
            color = NuvioTheme.colors.TextPrimary,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.tghub_connect_text),
            color = NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 560.dp)
        )
        Spacer(Modifier.height(24.dp))
        if (TelegramConfig.isConfigured) {
            Chip(
                text = stringResource(R.string.tghub_connect_button),
                selected = true,
                modifier = Modifier.focusRequester(focus),
                onClick = { open = true }
            )
        }
    }
    if (open) ShontiTelegramDialog(authState = authState, onDismiss = { open = false })
}

@Composable
private fun Hub(ready: TelegramAuthState.Ready, onNavigate: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, ShontiTelegramSeriesEntryPoint::class.java)
            .telegramSeriesManager()
    }
    var tab by rememberSaveable { mutableStateOf(HubTab.All) }
    var openChannel by remember { mutableStateOf<TelegramHub.HubChannel?>(null) }
    var addSeries by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    val seriesRevision by TelegramSeriesStore.revision.collectAsState()
    val channels by produceState<List<TelegramHub.HubChannel>?>(null, reload) {
        value = runCatching { TelegramHub.channels() }.getOrDefault(emptyList())
    }
    // Live states take longer (each channel's broadcast is looked up): the ones known from the last visit show
    // at once, and the check goes on in the background, also while a broadcast plays.
    val knownLive by TelegramLive.known.collectAsState()
    val checkingLive by TelegramLive.checking.collectAsState()
    LaunchedEffect(reload) { TelegramLive.refresh() }
    val live = remember(knownLive, checkingLive) {
        knownLive.orEmpty()
            .filter { it.state == TelegramLive.State.Live || it.state == TelegramLive.State.Scheduled }
            .takeIf { it.isNotEmpty() || !checkingLive }
    }
    val series = remember(seriesRevision) { TelegramSeriesStore.series() }

    fun play(route: suspend () -> String?) {
        scope.launch {
            val target = try { route() } catch (e: Exception) { if (e is CancellationException) throw e; null }
            if (target != null) onNavigate(target)
            else Toast.makeText(context, context.getString(R.string.tghub_play_failed), Toast.LENGTH_SHORT).show()
        }
    }
    val playLive: (TelegramLive.Channel) -> Unit = { channel ->
        play {
            // The local live server may start lazily: make sure it runs before taking its port.
            TelegramLiveServer.start()
            Screen.Player.createRoute(
                streamUrl = TelegramLiveServer.channelUrl(channel.chatId),
                title = channel.title,
                streamName = channel.title,
                headers = TelegramLiveServer.headersFor(TelegramLiveServer.channelUrl(channel.chatId)),
                contentType = "channel",
                addonName = TelegramLive.GROUP,
            )
        }
    }
    val openSeries: (TelegramSeriesDef) -> Unit = { def ->
        play {
            val connection = manager.ensureConnection() ?: return@play null
            Screen.Detail.createRoute(itemId = ServerItemRef(connection.id, def.id).encode(), itemType = "series")
        }
    }
    val playVideo: (TelegramHub.HubVideo) -> Unit = { video ->
        play {
            Screen.Player.createRoute(
                streamUrl = TelegramHub.streamUrl(video),
                title = video.title,
                streamName = video.chatTitle.ifBlank { "Telegram" },
                addonName = "Telegram",
                filename = video.title,
                videoSize = video.sizeBytes.takeIf { it > 0 },
            )
        }
    }

    BackHandler(enabled = openChannel != null) { openChannel = null }

    val current = openChannel
    Column(modifier = Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 28.dp)) {
        Header(
            accountLine = stringResource(R.string.tghub_account, ready.firstName, channels?.size ?: 0),
            title = current?.title ?: stringResource(R.string.tghub_title)
        )
        Spacer(Modifier.height(16.dp))
        if (current != null) {
            ChannelVideos(current, onPlay = playVideo)
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HubTab.entries.forEach { entry ->
                Chip(stringResource(entry.label), selected = tab == entry, onClick = { tab = entry })
            }
        }
        Spacer(Modifier.height(20.dp))
        if (tab == HubTab.Search) {
            SearchPane(onPlay = playVideo)
            return@Column
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(26.dp),
            contentPadding = PaddingValues(bottom = 48.dp)
        ) {
            if (tab == HubTab.All || tab == HubTab.Live) item(key = "live") {
                LiveSection(live, onPlay = playLive, onTogglePin = { TelegramLive.setPicked(it.chatId, !it.picked) })
            }
            if (tab == HubTab.All || tab == HubTab.Series) item(key = "series") {
                SeriesSection(series, onOpen = openSeries, onAdd = { addSeries = true })
            }
            if (tab == HubTab.All || tab == HubTab.Channels) item(key = "channels") {
                ChannelsSection(channels, onOpen = { openChannel = it })
            }
        }
    }
    if (addSeries) ShontiTelegramSeriesDialog(onDismiss = { addSeries = false; reload++ })
}

@Composable
private fun Header(accountLine: String, title: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(52.dp).clip(CircleShape).background(TelegramBlue),
            contentAlignment = Alignment.Center
        ) { Text("✈️", fontSize = 26.sp) }
        Spacer(Modifier.width(14.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            color = NuvioTheme.colors.TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            "● $accountLine",
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(NuvioTheme.colors.BackgroundCard)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun SectionTitle(title: String, hint: String?, live: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        if (live) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(LiveRed))
            Spacer(Modifier.width(10.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold)
        if (hint != null) {
            Spacer(Modifier.width(12.dp))
            Text(hint, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextTertiary)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = NuvioTheme.colors.TextSecondary, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun LiveSection(
    live: List<TelegramLive.Channel>?,
    onPlay: (TelegramLive.Channel) -> Unit,
    onTogglePin: (TelegramLive.Channel) -> Unit
) {
    Column {
        SectionTitle(stringResource(R.string.tghub_live_header), stringResource(R.string.tghub_live_hint), live = true)
        when {
            live == null -> Note(stringResource(R.string.tghub_live_checking))
            live.isEmpty() -> Note(stringResource(R.string.tghub_live_none))
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(live, key = { it.chatId }) { channel ->
                    LiveCard(channel, onClick = { onPlay(channel) }, onLongClick = { onTogglePin(channel) })
                }
            }
        }
    }
}

@Composable
private fun LiveCard(channel: TelegramLive.Channel, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val scheduled = channel.state == TelegramLive.State.Scheduled
    val photo = rememberChatPhoto(channel.chatId)
    Card(
        onClick = { if (!scheduled) onClick() },
        onLongClick = onLongClick,
        modifier = Modifier.width(320.dp).height(180.dp),
        shape = CardDefaults.shape(shape),
        border = focusBorder(shape),
        scale = CardDefaults.scale(focusedScale = 1.05f)
    ) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1C3B6B), Color(0xFF0B1424))))) {
            if (photo != null) {
                AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)))))
            Text(
                if (scheduled) "⏰ ${stringResource(R.string.tghub_live_scheduled)}" else "● LIVE",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (scheduled) Color(0xFF6B7280) else LiveRed)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                Text(channel.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (channel.picked) Text(stringResource(R.string.tghub_pinned), color = Color(0xFFCBD2DD), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SeriesSection(series: List<TelegramSeriesDef>, onOpen: (TelegramSeriesDef) -> Unit, onAdd: () -> Unit) {
    Column {
        SectionTitle(stringResource(R.string.tghub_series_header), stringResource(R.string.tghub_series_hint))
        if (series.isEmpty()) Note(stringResource(R.string.tghub_series_none))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(series, key = { it.id }) { def -> SeriesCard(def, onClick = { onOpen(def) }) }
            item(key = "add") { AddSeriesCard(onAdd) }
        }
    }
}

@Composable
private fun SeriesCard(def: TelegramSeriesDef, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val poster = def.poster ?: TelegramSeriesStore.posterFile(def.id)?.takeIf { it.exists() }
    val episodes = remember(def.id) { TelegramSeriesStore.episodes(def.id) }
    val newest = remember(def.id) { TelegramSeriesStore.index(def.id)?.files?.maxOfOrNull { it.date } ?: 0 }
    val isNew = newest > 0 && System.currentTimeMillis() / 1000 - newest < NEW_EPISODE_SECONDS
    val lastSeason = episodes.maxOfOrNull { it.season }
    Column(Modifier.width(150.dp)) {
        Card(
            onClick = onClick,
            modifier = Modifier.width(150.dp).height(225.dp),
            shape = CardDefaults.shape(shape),
            border = focusBorder(shape),
            scale = CardDefaults.scale(focusedScale = 1.06f)
        ) {
            Box(Modifier.fillMaxSize().background(NuvioTheme.colors.SurfaceVariant)) {
                if (poster != null) {
                    AsyncImage(model = poster, contentDescription = def.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0xCC000000)))))
                Text(
                    def.name,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                )
                if (isNew) {
                    Text(
                        stringResource(R.string.tghub_new_episode),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(TelegramBlue)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (lastSeason != null) {
            Text(
                stringResource(R.string.tghub_series_count, lastSeason, episodes.size),
                color = NuvioTheme.colors.TextTertiary,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

@Composable
private fun AddSeriesCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Card(
        onClick = onClick,
        modifier = Modifier.width(150.dp).height(225.dp),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard),
        border = focusBorder(shape),
        scale = CardDefaults.scale(focusedScale = 1.06f)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.tghub_series_add), color = NuvioTheme.colors.TextSecondary, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ChannelsSection(channels: List<TelegramHub.HubChannel>?, onOpen: (TelegramHub.HubChannel) -> Unit) {
    Column {
        SectionTitle(stringResource(R.string.tghub_channels_header), stringResource(R.string.tghub_channels_hint))
        when {
            channels == null -> Note(stringResource(R.string.tghub_loading))
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(channels, key = { it.chatId }) { channel -> ChannelBubble(channel, onClick = { onOpen(channel) }) }
            }
        }
    }
}

@Composable
private fun ChannelBubble(channel: TelegramHub.HubChannel, onClick: () -> Unit) {
    val photo = rememberChatPhoto(channel.chatId)
    Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Card(
                onClick = onClick,
                modifier = Modifier.size(92.dp),
                shape = CardDefaults.shape(CircleShape),
                border = focusBorder(CircleShape),
                scale = CardDefaults.scale(focusedScale = 1.1f)
            ) {
                Box(Modifier.fillMaxSize().background(avatarColor(channel.chatId)), contentAlignment = Alignment.Center) {
                    Text(channel.title.take(1), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    if (photo != null) {
                        AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            if (channel.unread > 0) {
                Text(
                    if (channel.unread > 99) "99+" else channel.unread.toString(),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .clip(RoundedCornerShape(12.dp))
                        .background(TelegramBlue)
                        .padding(horizontal = 7.dp, vertical = 1.dp)
                )
            }
        }
        Text(
            channel.title,
            color = NuvioTheme.colors.TextSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun ChannelVideos(channel: TelegramHub.HubChannel, onPlay: (TelegramHub.HubVideo) -> Unit) {
    val videos by produceState<List<TelegramHub.HubVideo>?>(null, channel.chatId) {
        value = runCatching { TelegramHub.channelVideos(channel.chatId, channel.title) }.getOrDefault(emptyList())
    }
    when {
        videos == null -> Note(stringResource(R.string.tghub_loading))
        videos.isNullOrEmpty() -> Note(stringResource(R.string.tghub_videos_none))
        else -> VideoList(videos.orEmpty(), onPlay)
    }
}

@Composable
private fun SearchPane(onPlay: (TelegramHub.HubVideo) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val results by produceState<List<TelegramHub.HubVideo>?>(emptyList(), submitted) {
        if (submitted.isBlank()) { value = emptyList(); return@produceState }
        value = null
        value = runCatching { TelegramHub.search(submitted) }.getOrDefault(emptyList())
    }
    Column {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { androidx.compose.material3.Text(stringResource(R.string.tghub_search_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitted = query }),
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        when {
            results == null -> Note(stringResource(R.string.tghub_loading))
            submitted.isNotBlank() && results.isNullOrEmpty() -> Note(stringResource(R.string.tghub_search_none))
            else -> VideoList(results.orEmpty(), onPlay)
        }
    }
}

@Composable
private fun VideoList(videos: List<TelegramHub.HubVideo>, onPlay: (TelegramHub.HubVideo) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 48.dp)) {
        items(videos, key = { "${it.chatId}_${it.messageId}" }) { video ->
            val shape = RoundedCornerShape(10.dp)
            Card(
                onClick = { onPlay(video) },
                modifier = Modifier.fillMaxWidth(),
                shape = CardDefaults.shape(shape),
                colors = CardDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    focusedContainerColor = NuvioTheme.colors.FocusBackground
                ),
                border = focusBorder(shape),
                scale = CardDefaults.scale(focusedScale = 1.01f)
            ) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("▶", color = TelegramBlue, fontSize = 22.sp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(video.title, color = NuvioTheme.colors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(
                            details(video),
                            color = NuvioTheme.colors.TextTertiary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun details(video: TelegramHub.HubVideo): String = listOfNotNull(
    video.chatTitle.takeIf { it.isNotBlank() },
    video.durationSec.takeIf { it > 0 }?.let { heEn("${it / 60} דק'", "${it / 60} min") },
    video.sizeBytes.takeIf { it > 0 }?.let {
        if (it >= 1024L * 1024 * 1024) String.format(java.util.Locale.US, "%.1f GB", it / (1024.0 * 1024 * 1024)) else "${it / (1024 * 1024)} MB"
    },
    video.date.takeIf { it > 0 }?.let {
        java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(java.util.Date(it * 1000L))
    },
).joinToString(" · ")

@Composable
private fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Color.White else NuvioTheme.colors.BackgroundCard,
            contentColor = if (selected) Color(0xFF0A0E16) else NuvioTheme.colors.TextSecondary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.TextPrimary
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    ) {
        Text(
            text,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun focusBorder(shape: androidx.compose.ui.graphics.Shape) = CardDefaults.border(
    border = Border(border = BorderStroke(0.dp, Color.Transparent), shape = shape),
    focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
)

/** The chat's photo, downloaded once by [TelegramLive.photo] and kept in the cache. */
@Composable
private fun rememberChatPhoto(chatId: Long): File? {
    val photo by produceState<File?>(null, chatId) {
        value = runCatching { TelegramLive.photo(chatId) }.getOrNull()
    }
    return photo
}

private fun avatarColor(chatId: Long): Color {
    val palette = listOf(0xFF1C6B3A, 0xFF2B3A67, 0xFF8A5A1C, 0xFF8A1C3A, 0xFF5A1C8A, 0xFF1C5A8A, 0xFF5A2B5A)
    return Color(palette[((chatId % palette.size + palette.size) % palette.size).toInt()])
}

private const val NEW_EPISODE_SECONDS = 3L * 24 * 3600
