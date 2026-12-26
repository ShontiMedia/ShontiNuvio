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
import com.nuvio.app.shonti.heEn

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

private enum class HubTab(private val he: String, private val en: String) {
    All("הכל", "All"),
    Live("🔴 לייב עכשיו", "🔴 Live now"),
    Series("📺 הסדרות שלי", "📺 My series"),
    Channels("💬 הערוצים שלי", "💬 My channels"),
    Search("🔍 חיפוש", "🔍 Search"),
    ;
    val label: String get() = heEn(he, en)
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

    // A series tapped on the Home row opens straight away; series made on the viewer's other devices are picked up.
    LaunchedEffect(Unit) {
        TelegramSeriesCloud.requestSync()
        TelegramHub.takePendingSeries()?.let { openSeries = it }
        TelegramHub.openRequests.collect { TelegramHub.takePendingSeries()?.let { openSeries = it } }
    }

    PlatformBackHandler(enabled = openChannel != null || openSeries != null) {
        if (openSeries != null) openSeries = null else openChannel = null
    }

    val seriesRevision by TelegramHub.seriesRevision.collectAsState()
    val channels by produceState<List<TelegramHub.HubChannel>?>(null, signedIn, reload) {
        value = if (!signedIn) null else runCatching { TelegramHub.channels() }.getOrDefault(emptyList())
    }
    // Live states take longer (each channel's broadcast is looked up): the ones known from the last visit show
    // at once, and the check goes on in the background, also while a broadcast plays.
    val knownLive by TelegramLive.known.collectAsState()
    val checkingLive by TelegramLive.checking.collectAsState()
    LaunchedEffect(signedIn, reload) { if (signedIn) TelegramLive.refresh() }
    val live = remember<List<TelegramLive.Channel>?>(knownLive, checkingLive, signedIn) {
        if (!signedIn) return@remember null
        knownLive.orEmpty()
            .filter { it.state == TelegramLive.State.Live || it.state == TelegramLive.State.Scheduled }
            .takeIf { it.isNotEmpty() || !checkingLive }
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
            NuvioToastController.show(heEn("השידור עוד לא התחיל", "The broadcast hasn't started yet"))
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
    val title = currentSeries?.name ?: currentChannel?.title ?: heEn("טלגרם", "Telegram")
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
                        subtitle = heEn("עונה ${episode.season} · ${episode.label}", "Season ${episode.season} · ${episode.label}"),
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
                NuvioToastController.show(heEn("הוסר מהסדרות שלי", "Removed from my series"))
            })
            currentChannel != null -> channelVideos(
                channel = currentChannel,
                onPlay = playVideo,
                onAddSeries = { addSeriesFrom = currentChannel },
            )
            else -> {
                item(key = "account") {
                    Text(
                        heEn("● מחובר · ${channels?.size ?: 0} ערוצים וקבוצות", "● Connected · ${channels?.size ?: 0} channels and groups"),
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
                                NuvioToastController.show(heEn("בחרו ערוץ ולחצו \"הוספה לסדרות שלי\"", "Pick a channel and tap \"Add to my series\""), 4000L)
                            })
                        }
                        if (tab == HubTab.All) item(key = "channels") {
                            ChannelsRow(channels, onOpen = { openChannel = it }, onAll = { tab = HubTab.Channels })
                        }
                    }
                }
                item(key = "refresh") {
                    Text(
                        heEn("↻ רענון", "↻ Refresh"),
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
            if (TelegramHub.isConnected()) heEn("מתחבר לטלגרם…", "Connecting to Telegram…") else heEn("טלגרם לא מחובר", "Telegram not connected"),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            heEn("מתחברים בהגדרות > שונטי > חיבור טלגרם, ואז רואים כאן שידורים חיים, סדרות וסרטונים מהערוצים שלכם.", "Connect in Settings > Shonti > Connect Telegram, then see live broadcasts, series and videos from your channels here."),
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
        SectionTitle(heEn("משדרים עכשיו", "Live now"), heEn("📌 מצמיד את הערוץ ל-Live TV", "📌 pins the channel to Live TV"), live = true)
        when {
            live == null -> Note(heEn("בודק אילו ערוצים משדרים…", "Checking which channels are live…"))
            live.isEmpty() -> Note(heEn("אף ערוץ שלכם לא משדר כרגע.", "None of your channels is live right now."))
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
            if (scheduled) heEn("⏰ מתוזמן", "⏰ Scheduled") else "● LIVE",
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
            if (channel.picked) Text(heEn("מוצמד ל-Live TV", "Pinned to Live TV"), color = Color(0xFFCBD2DD), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SeriesSection(series: List<TelegramHub.HubSeries>, onOpen: (TelegramHub.HubSeries) -> Unit, onAdd: () -> Unit) {
    Column {
        SectionTitle(heEn("📺 הסדרות שלי", "📺 My series"), heEn("ערוצים ששמרתם כסדרה · עונות ופרקים לפי שמות הקבצים", "Channels you saved as a series · seasons and episodes from file names"))
        if (series.isEmpty()) Note(heEn("עוד אין סדרות. פותחים ערוץ ולוחצים \"הוספה לסדרות שלי\".", "No series yet. Open a channel and tap \"Add to my series\"."))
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
                    Text(heEn("＋\nהוספת סדרה\nמערוץ", "＋\nAdd series\nfrom channel"), color = MaterialTheme.nuvio.colors.textSecondary, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun SeriesCard(def: TelegramHub.HubSeries, onClick: () -> Unit) {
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
                model = def.poster ?: TelegramLiveHttp.logoUrl(def.chatId),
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
                    heEn("פרק חדש", "New episode"),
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
                heEn("עונה ${episodes.maxOf { it.season }} · ${episodes.size} פרקים", "Season ${episodes.maxOf { it.season }} · ${episodes.size} episodes"),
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
            Box(Modifier.weight(1f)) { SectionTitle(heEn("💬 הערוצים שלי", "💬 My channels"), heEn("מספר = הודעות שלא נקראו · לחיצה פותחת את הסרטונים", "Number = unread messages · tap to open the videos")) }
            Text(heEn("הכל", "All"), color = TelegramBlue, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onAll).padding(8.dp))
        }
        when {
            channels == null -> Note(heEn("טוען…", "Loading…"))
            channels.isEmpty() -> Note(heEn("לא נמצאו ערוצים או קבוצות בחשבון.", "No channels or groups found in the account."))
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
        channels == null -> item(key = "ch_loading") { Note(heEn("טוען…", "Loading…")) }
        channels.isEmpty() -> item(key = "ch_none") { Note(heEn("לא נמצאו ערוצים או קבוצות בחשבון.", "No channels or groups found in the account.")) }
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
                        (if (channel.isChannel) heEn("ערוץ", "Channel") else heEn("קבוצה", "Group")) + (if (TelegramHub.isSeries(channel.chatId)) heEn(" · 📺 סדרה", " · 📺 Series") else ""),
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
            if (isSeries) heEn("📺 כבר בסדרות שלי (הוספה עם מילת סינון)", "📺 Already in my series (add with a filter word)") else heEn("📺 הוספה לסדרות שלי", "📺 Add to my series"),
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
            list == null -> Note(heEn("טוען את הסרטונים של הערוץ…", "Loading the channel's videos…"))
            list.isEmpty() -> Note(heEn("לא נמצאו סרטונים בערוץ הזה.", "No videos found in this channel."))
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
                Chip(heEn("↻ רענון", "↻ Refresh"), selected = false, onClick = { refresh++ })
                Chip(heEn("🗑 הסרה מהסדרות שלי", "🗑 Remove from my series"), selected = false, onClick = onRemove)
            }
            if (series.keywords.isNotEmpty()) {
                Text(heEn("רק פוסטים עם: ${series.keywords.joinToString(", ")}", "Only posts with: ${series.keywords.joinToString(", ")}"), color = MaterialTheme.nuvio.colors.textMuted, fontSize = 12.sp)
            }
            val list = episodes
            when {
                list == null -> Note(heEn("קורא את הפרקים מהערוץ…", "Reading the episodes from the channel…"))
                list.isEmpty() -> Note(heEn("לא נמצאו פרקים בערוץ.", "No episodes found in the channel."))
                else -> {
                    val seasons = list.map { it.season }.distinct().sorted()
                    val selected = season?.takeIf { it in seasons } ?: seasons.last()
                    if (seasons.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons, key = { it }) { s -> Chip(heEn("עונה $s", "Season $s"), selected = s == selected, onClick = { season = s }) }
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
                                episode.files.size.takeIf { it > 1 }?.let { heEn("$it גרסאות", "$it versions") },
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
            placeholder = { Text(heEn("חיפוש סרטונים בכל הצ'אטים שלכם", "Search videos in all your chats")) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitted = query }),
            modifier = Modifier.fillMaxWidth(),
        )
        val list = results
        when {
            list == null -> Note(heEn("מחפש…", "Searching…"))
            submitted.isNotBlank() && list.isEmpty() -> Note(heEn("לא נמצא כלום.", "Nothing found."))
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
                    video.durationSec.takeIf { it > 0 }?.let { heEn("${it / 60} דק'", "${it / 60} min") },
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
        title = { Text(heEn("הוספה לסדרות שלי", "Add to my series")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(heEn("הפרקים נקראים מהסרטונים של הערוץ ומתחלקים לעונות ופרקים לפי שמות הקבצים.", "Episodes are read from the channel's videos and split into seasons and episodes by file name."), fontSize = 13.sp)
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(heEn("שם הסדרה", "Series name")) })
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    label = { Text(heEn("מילת סינון (לא חובה)", "Filter word (optional)")) },
                    placeholder = { Text(heEn("לערוץ עם כמה סדרות: מילה משם הסדרה", "For a channel with several series: a word from the series name")) },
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
            ) { Text(heEn("הוספה", "Add")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(heEn("ביטול", "Cancel")) } },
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
        seconds < 3600 -> heEn("עכשיו", "now")
        seconds < 86_400 -> heEn("לפני ${seconds / 3600} שע'", "${seconds / 3600}h ago")
        seconds < 2 * 86_400 -> heEn("אתמול", "yesterday")
        seconds < 60 * 86_400 -> heEn("לפני ${seconds / 86_400} ימים", "${seconds / 86_400} days ago")
        else -> heEn("לפני ${seconds / (30 * 86_400)} חודשים", "${seconds / (30 * 86_400)} months ago")
    }
}

private fun avatarColor(chatId: Long): Color {
    val palette = listOf(0xFF1C6B3A, 0xFF2B3A67, 0xFF8A5A1C, 0xFF8A1C3A, 0xFF5A1C8A, 0xFF1C5A8A, 0xFF5A2B5A)
    return Color(palette[((chatId % palette.size + palette.size) % palette.size).toInt()])
}
