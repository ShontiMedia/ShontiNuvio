@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.app.features.telegram.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.telegram.live.TelegramLive
import com.nuvio.app.features.telegram.live.TelegramLiveHttp
import com.nuvio.app.features.telegram.live.TelegramLiveServer

/** What the Telegram screen asks the app to play. */
data class TelegramHubPlayback(
    val id: String,
    val title: String,
    val url: String,
    val subtitle: String,
    val isLive: Boolean,
    val logoUrl: String? = null,
    val fileName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
)

private val TelegramBlue = Color(0xFF229ED9)
private val LiveRed = Color(0xFFEF4444)

private enum class HubTab(val label: String) {
    All("הכל"),
    Live("🔴 לייב עכשיו"),
    Series("📺 הסדרות שלי"),
    Channels("💬 הערוצים שלי"),
    Search("🔍 חיפוש"),
}

/**
 * ShontiNuvio (phone port of the TV app's Telegram screen): everything from the viewer's Telegram in one place.
 * Live broadcasts of their channels (play, or pin to Live TV), their series (channels kept as a series, by season
 * and episode), their channels with unread counts (tap lists the channel's videos) and a search of video posts
 * across all their chats.
 */
@Composable
fun TelegramHubScreen(
    onBack: () -> Unit,
    onPlay: (TelegramHubPlayback) -> Unit,
    modifier: Modifier = Modifier,
) {
    val signedIn by TelegramHub.signedIn.collectAsState(initial = TelegramHub.isSignedIn())
    var tab by rememberSaveable { mutableStateOf(HubTab.All) }
    var openChannel by remember { mutableStateOf<TelegramHub.HubChannel?>(null) }
    var openSeries by remember { mutableStateOf<TelegramHub.HubSeries?>(null) }
    var addSeriesFrom by remember { mutableStateOf<TelegramHub.HubChannel?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    PlatformBackHandler(enabled = openChannel != null || openSeries != null) {
        if (openSeries != null) openSeries = null else openChannel = null
    }

    val liveRevision by TelegramLive.revision.collectAsState()
    val seriesRevision by TelegramHub.seriesRevision.collectAsState()
    val channels by produceState<List<TelegramHub.HubChannel>?>(null, signedIn, reload) {
        value = if (!signedIn) null else runCatching { TelegramHub.channels() }.getOrDefault(emptyList())
    }
    // Live states take longer (each channel's broadcast is looked up), so they load on their own.
    val live by produceState<List<TelegramLive.Channel>?>(null, signedIn, reload, liveRevision) {
        value = if (!signedIn) null else runCatching { TelegramLive.channels() }.getOrDefault(emptyList())
            .filter { it.state == TelegramLive.State.Live || it.state == TelegramLive.State.Scheduled }
    }
    val series = remember(seriesRevision) { TelegramHub.series() }
    // Reads each series' episodes once, so the cards show their season, count and the "new episode" tag.
    val seriesLoaded by produceState(0, series, signedIn) {
        if (!signedIn) return@produceState
        series.forEach { def ->
            if (TelegramHub.cachedEpisodes(def) == null) {
                runCatching { TelegramHub.episodes(def) }
                value++
            }
        }
    }

    val playVideo: (TelegramHub.HubVideo) -> Unit = { video ->
        onPlay(
            TelegramHubPlayback(
                id = "tgmsg:${video.chatId}:${video.messageId}",
                title = video.title,
                url = TelegramHub.streamUrl(video),
                subtitle = video.chatTitle.ifBlank { "Telegram" },
                isLive = false,
                logoUrl = TelegramLiveHttp.logoUrl(video.chatId),
                fileName = video.fileName.ifBlank { null },
            ),
        )
    }
    val playLive: (TelegramLive.Channel) -> Unit = { channel ->
        if (channel.state != TelegramLive.State.Live) {
            NuvioToastController.show("השידור עוד לא התחיל")
        } else {
            // The local live server may not run yet: start it before taking its port.
            TelegramLiveServer.start()
            onPlay(
                TelegramHubPlayback(
                    id = "tg${channel.chatId}",
                    title = channel.title,
                    url = TelegramLiveHttp.channelUrl(channel.chatId),
                    subtitle = TelegramLive.GROUP,
                    isLive = true,
                    logoUrl = TelegramLiveHttp.logoUrl(channel.chatId),
                ),
            )
        }
    }

    val currentChannel = openChannel
    val currentSeries = openSeries
    val title = currentSeries?.name ?: currentChannel?.title ?: "טלגרם"
    val headerBack: () -> Unit = {
        when {
            openSeries != null -> openSeries = null
            openChannel != null -> openChannel = null
            else -> onBack()
        }
    }

    NuvioScreen(modifier = modifier.fillMaxSize()) {
        stickyHeader(key = "tghub_header") {
            NuvioScreenHeader(title = title, onBack = headerBack)
        }
        if (!signedIn) {
            item(key = "connect") { ConnectNote() }
            return@NuvioScreen
        }
        when {
            currentSeries != null -> seriesEpisodes(currentSeries, onPlay = { video, episode ->
                onPlay(
                    TelegramHubPlayback(
                        id = "tgmsg:${video.chatId}:${video.messageId}",
                        title = currentSeries.name,
                        url = TelegramHub.streamUrl(video),
                        subtitle = "עונה ${episode.season} · ${episode.label}",
                        isLive = false,
                        logoUrl = TelegramLiveHttp.logoUrl(video.chatId),
                        fileName = video.fileName.ifBlank { null },
                        seasonNumber = episode.season,
                        episodeNumber = episode.episode,
                    ),
                )
            }, onRemove = {
                TelegramHub.removeSeries(currentSeries)
                openSeries = null
                NuvioToastController.show("הוסר מהסדרות שלי")
            })
            currentChannel != null -> channelVideos(
                channel = currentChannel,
                onPlay = playVideo,
                onAddSeries = { addSeriesFrom = currentChannel },
            )
            else -> {
                item(key = "account") {
                    Text(
                        "● מחובר · ${channels?.size ?: 0} ערוצים וקבוצות",
                        color = MaterialTheme.nuvio.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                item(key = "tabs") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(HubTab.entries, key = { it.name }) { entry ->
                            Chip(entry.label, selected = tab == entry, onClick = { tab = entry })
                        }
                    }
                }
                when (tab) {
                    HubTab.Search -> item(key = "search") { SearchPane(onPlay = playVideo) }
                    HubTab.Channels -> channelList(channels, onOpen = { openChannel = it })
                    else -> {
                        if (tab == HubTab.All || tab == HubTab.Live) item(key = "live") {
                            LiveSection(live, onPlay = playLive, onTogglePin = { TelegramLive.setPicked(it.chatId, !it.picked) })
                        }
                        if (tab == HubTab.All || tab == HubTab.Series) item(key = "series_$seriesLoaded") {
                            SeriesSection(series, onOpen = { openSeries = it }, onAdd = {
                                tab = HubTab.Channels
                                NuvioToastController.show("בחרו ערוץ ולחצו \"הוספה לסדרות שלי\"", 4000L)
                            })
                        }
                        if (tab == HubTab.All) item(key = "channels") {
                            ChannelsRow(channels, onOpen = { openChannel = it }, onAll = { tab = HubTab.Channels })
                        }
                    }
                }
                item(key = "refresh") {
                    Text(
                        "↻ רענון",
                        color = TelegramBlue,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { reload++ }.padding(8.dp),
                    )
                }
            }
        }
    }

    addSeriesFrom?.let { channel ->
        AddSeriesDialog(
            channel = channel,
            onDismiss = { addSeriesFrom = null },
            onAdd = { series ->
                TelegramHub.addSeries(series)
                addSeriesFrom = null
                openChannel = null
                openSeries = series
            },
        )
    }
}

@Composable
private fun ConnectNote() {
    val colors = MaterialTheme.nuvio.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("✈️", fontSize = 56.sp)
        Spacer(Modifier.height(12.dp))
        Text(
            if (TelegramHub.isConnected()) "מתחבר לטלגרם…" else "טלגרם לא מחובר",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "מתחברים בהגדרות > שונטי > חיבור טלגרם, ואז רואים כאן שידורים חיים, סדרות וסרטונים מהערוצים שלכם.",
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SectionTitle(title: String, hint: String?, live: Boolean = false) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (live) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(LiveRed))
                Spacer(Modifier.width(8.dp))
            }
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.Bold)
        }
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textMuted)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.nuvio.colors.textSecondary, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun LiveSection(
    live: List<TelegramLive.Channel>?,
    onPlay: (TelegramLive.Channel) -> Unit,
    onTogglePin: (TelegramLive.Channel) -> Unit,
) {
    Column {
        SectionTitle("משדרים עכשיו", "📌 מצמיד את הערוץ ל-Live TV", live = true)
        when {
            live == null -> Note("בודק אילו ערוצים משדרים…")
            live.isEmpty() -> Note("אף ערוץ שלכם לא משדר כרגע.")
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(live, key = { it.chatId }) { channel ->
                    LiveCard(channel, onClick = { onPlay(channel) }, onTogglePin = { onTogglePin(channel) })
                }
            }
        }
    }
}

@Composable
private fun LiveCard(channel: TelegramLive.Channel, onClick: () -> Unit, onTogglePin: () -> Unit) {
    val scheduled = channel.state == TelegramLive.State.Scheduled
    Box(
        Modifier
            .width(240.dp)
            .height(135.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1C3B6B), Color(0xFF0B1424))))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = TelegramLiveHttp.logoUrl(channel.chatId),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)))))
        Text(
            if (scheduled) "⏰ מתוזמן" else "● LIVE",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (scheduled) Color(0xFF6B7280) else LiveRed)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Text(
            "📌",
            fontSize = 16.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(CircleShape)
                .background(if (channel.picked) TelegramBlue else Color(0x66000000))
                .clickable(onClick = onTogglePin)
                .padding(6.dp),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(channel.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.picked) Text("מוצמד ל-Live TV", color = Color(0xFFCBD2DD), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SeriesSection(series: List<TelegramHub.HubSeries>, onOpen: (TelegramHub.HubSeries) -> Unit, onAdd: () -> Unit) {
    Column {
        SectionTitle("📺 הסדרות שלי", "ערוצים ששמרתם כסדרה · עונות ופרקים לפי שמות הקבצים")
        if (series.isEmpty()) Note("עוד אין סדרות. פותחים ערוץ ולוחצים \"הוספה לסדרות שלי\".")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(series, key = { it.id }) { def -> SeriesCard(def, onClick = { onOpen(def) }) }
            item(key = "add") {
                Box(
                    Modifier
                        .width(110.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.nuvio.colors.surfaceCard)
                        .clickable(onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("＋\nהוספת סדרה\nמערוץ", color = MaterialTheme.nuvio.colors.textSecondary, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun SeriesCard(def: TelegramHub.HubSeries, onClick: () -> Unit) {
    val episodes = TelegramHub.cachedEpisodes(def)
    val newest = episodes?.maxOfOrNull { it.newest } ?: 0
    val isNew = newest > 0 && TelegramHub.nowSeconds() - newest < TelegramHub.NEW_EPISODE_SECONDS
    Column(Modifier.width(110.dp)) {
        Box(
            Modifier
                .width(110.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .background(avatarColor(def.chatId))
                .clickable(onClick = onClick),
        ) {
            Text(def.name.take(1), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            AsyncImage(
                model = TelegramLiveHttp.logoUrl(def.chatId),
                contentDescription = def.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0xCC000000)))))
            Text(
                def.name,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            )
            if (isNew) {
                Text(
                    "פרק חדש",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(TelegramBlue)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        if (episodes != null && episodes.isNotEmpty()) {
            Text(
                "עונה ${episodes.maxOf { it.season }} · ${episodes.size} פרקים",
                color = MaterialTheme.nuvio.colors.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ChannelsRow(channels: List<TelegramHub.HubChannel>?, onOpen: (TelegramHub.HubChannel) -> Unit, onAll: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle("💬 הערוצים שלי", "מספר = הודעות שלא נקראו · לחיצה פותחת את הסרטונים") }
            Text("הכל", color = TelegramBlue, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onAll).padding(8.dp))
        }
        when {
            channels == null -> Note("טוען…")
            channels.isEmpty() -> Note("לא נמצאו ערוצים או קבוצות בחשבון.")
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(channels.take(40), key = { it.chatId }) { channel ->
                    Column(
                        Modifier.width(76.dp).clickable { onOpen(channel) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ChannelAvatar(channel, 64)
                        Text(
                            channel.title,
                            color = MaterialTheme.nuvio.colors.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.channelList(channels: List<TelegramHub.HubChannel>?, onOpen: (TelegramHub.HubChannel) -> Unit) {
    when {
        channels == null -> item(key = "ch_loading") { Note("טוען…") }
        channels.isEmpty() -> item(key = "ch_none") { Note("לא נמצאו ערוצים או קבוצות בחשבון.") }
        else -> items(channels, key = { "ch_${it.chatId}" }) { channel ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpen(channel) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChannelAvatar(channel, 48)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(channel.title, color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (channel.isChannel) "ערוץ" else "קבוצה") + (if (TelegramHub.isSeries(channel.chatId)) " · 📺 סדרה" else ""),
                        color = MaterialTheme.nuvio.colors.textMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelAvatar(channel: TelegramHub.HubChannel, sizeDp: Int) {
    Box {
        Box(
            Modifier.size(sizeDp.dp).clip(CircleShape).background(avatarColor(channel.chatId)),
            contentAlignment = Alignment.Center,
        ) {
            Text(channel.title.take(1), color = Color.White, fontSize = (sizeDp / 2.6).sp, fontWeight = FontWeight.Bold)
            AsyncImage(
                model = TelegramLiveHttp.logoUrl(channel.chatId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (channel.unread > 0) {
            Text(
                if (channel.unread > 99) "99+" else channel.unread.toString(),
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .clip(RoundedCornerShape(10.dp))
                    .background(TelegramBlue)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

private fun LazyListScope.channelVideos(
    channel: TelegramHub.HubChannel,
    onPlay: (TelegramHub.HubVideo) -> Unit,
    onAddSeries: () -> Unit,
) {
    item(key = "cv_actions_${channel.chatId}") {
        val isSeries = TelegramHub.isSeries(channel.chatId)
        Chip(
            if (isSeries) "📺 כבר בסדרות שלי (הוספה עם מילת סינון)" else "📺 הוספה לסדרות שלי",
            selected = false,
            onClick = onAddSeries,
        )
    }
    item(key = "cv_list_${channel.chatId}") {
        val videos by produceState<List<TelegramHub.HubVideo>?>(null, channel.chatId) {
            value = runCatching { TelegramHub.channelVideos(channel.chatId, channel.title) }.getOrDefault(emptyList())
        }
        val list = videos
        when {
            list == null -> Note("טוען את הסרטונים של הערוץ…")
            list.isEmpty() -> Note("לא נמצאו סרטונים בערוץ הזה.")
            else -> VideoList(list, onPlay)
        }
    }
}

private fun LazyListScope.seriesEpisodes(
    series: TelegramHub.HubSeries,
    onPlay: (TelegramHub.HubVideo, TelegramHub.HubEpisode) -> Unit,
    onRemove: () -> Unit,
) {
    item(key = "se_${series.id}") {
        var refresh by remember(series.id) { mutableIntStateOf(0) }
        val episodes by produceState(TelegramHub.cachedEpisodes(series), series.id, refresh) {
            value = runCatching { TelegramHub.episodes(series, refresh = refresh > 0) }.getOrDefault(emptyList())
        }
        var season by remember(series.id) { mutableStateOf<Int?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("↻ רענון", selected = false, onClick = { refresh++ })
                Chip("🗑 הסרה מהסדרות שלי", selected = false, onClick = onRemove)
            }
            if (series.keywords.isNotEmpty()) {
                Text("רק פוסטים עם: ${series.keywords.joinToString(", ")}", color = MaterialTheme.nuvio.colors.textMuted, fontSize = 12.sp)
            }
            val list = episodes
            when {
                list == null -> Note("קורא את הפרקים מהערוץ…")
                list.isEmpty() -> Note("לא נמצאו פרקים בערוץ.")
                else -> {
                    val seasons = list.map { it.season }.distinct().sorted()
                    val selected = season?.takeIf { it in seasons } ?: seasons.last()
                    if (seasons.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons, key = { it }) { s -> Chip("עונה $s", selected = s == selected, onClick = { season = s }) }
                        }
                    }
                    val now = TelegramHub.nowSeconds()
                    list.filter { it.season == selected }.forEach { episode ->
                        val best = episode.files.first()
                        val isNew = episode.newest > 0 && now - episode.newest < TelegramHub.NEW_EPISODE_SECONDS
                        VideoRow(
                            title = (if (isNew) "🆕 " else "") + episode.label,
                            details = listOfNotNull(
                                sizeText(best.sizeBytes),
                                ageText(episode.newest, now),
                                episode.files.size.takeIf { it > 1 }?.let { "$it גרסאות" },
                            ).joinToString(" · "),
                            onClick = { onPlay(best, episode) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPane(onPlay: (TelegramHub.HubVideo) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val results by produceState<List<TelegramHub.HubVideo>?>(emptyList(), submitted) {
        if (submitted.isBlank()) {
            value = emptyList()
            return@produceState
        }
        value = null
        value = runCatching { TelegramHub.search(submitted) }.getOrDefault(emptyList())
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("חיפוש סרטונים בכל הצ'אטים שלכם") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitted = query }),
            modifier = Modifier.fillMaxWidth(),
        )
        val list = results
        when {
            list == null -> Note("מחפש…")
            submitted.isNotBlank() && list.isEmpty() -> Note("לא נמצא כלום.")
            else -> VideoList(list, onPlay)
        }
    }
}

@Composable
private fun VideoList(videos: List<TelegramHub.HubVideo>, onPlay: (TelegramHub.HubVideo) -> Unit) {
    val now = TelegramHub.nowSeconds()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        videos.forEach { video ->
            VideoRow(
                title = video.title,
                details = listOfNotNull(
                    video.chatTitle.takeIf { it.isNotBlank() },
                    video.durationSec.takeIf { it > 0 }?.let { "${it / 60} דק'" },
                    sizeText(video.sizeBytes),
                    ageText(video.date, now),
                ).joinToString(" · "),
                onClick = { onPlay(video) },
            )
        }
    }
}

@Composable
private fun VideoRow(title: String, details: String, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceCard)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("▶", color = TelegramBlue, fontSize = 20.sp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            if (details.isNotBlank()) {
                Text(details, color = colors.textMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AddSeriesDialog(
    channel: TelegramHub.HubChannel,
    onDismiss: () -> Unit,
    onAdd: (TelegramHub.HubSeries) -> Unit,
) {
    var name by remember(channel.chatId) { mutableStateOf(channel.title) }
    var keyword by remember(channel.chatId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("הוספה לסדרות שלי") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("הפרקים נקראים מהסרטונים של הערוץ ומתחלקים לעונות ופרקים לפי שמות הקבצים.", fontSize = 13.sp)
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("שם הסדרה") })
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    label = { Text("מילת סינון (לא חובה)") },
                    placeholder = { Text("לערוץ עם כמה סדרות: מילה משם הסדרה") },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val keywords = keyword.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onAdd(TelegramHub.HubSeries(channel.chatId, name.trim(), keywords))
                },
            ) { Text("הוספה") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Text(
        text,
        color = if (selected) Color(0xFF0A0E16) else colors.textSecondary,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        fontSize = 14.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Color.White else colors.surfaceCard)
            .border(1.dp, if (selected) Color.White else colors.borderSubtle, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

private fun sizeText(bytes: Long): String? = bytes.takeIf { it > 0 }?.let {
    if (it >= 1024L * 1024 * 1024) {
        val tenths = it * 10 / (1024L * 1024 * 1024)
        "${tenths / 10}.${tenths % 10} GB"
    } else {
        "${it / (1024 * 1024)} MB"
    }
}

private fun ageText(date: Int, now: Long): String? {
    if (date <= 0) return null
    val seconds = (now - date).coerceAtLeast(0)
    return when {
        seconds < 3600 -> "עכשיו"
        seconds < 86_400 -> "לפני ${seconds / 3600} שע'"
        seconds < 2 * 86_400 -> "אתמול"
        seconds < 60 * 86_400 -> "לפני ${seconds / 86_400} ימים"
        else -> "לפני ${seconds / (30 * 86_400)} חודשים"
    }
}

private fun avatarColor(chatId: Long): Color {
    val palette = listOf(0xFF1C6B3A, 0xFF2B3A67, 0xFF8A5A1C, 0xFF8A1C3A, 0xFF5A1C8A, 0xFF1C5A8A, 0xFF5A2B5A)
    return Color(palette[((chatId % palette.size + palette.size) % palette.size).toInt()])
}
