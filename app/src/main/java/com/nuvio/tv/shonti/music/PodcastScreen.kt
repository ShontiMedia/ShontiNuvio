package com.nuvio.tv.shonti.music

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The podcasts half of the music screen: its own search, shows and "carry on listening", apart from the songs. */
internal fun LazyListScope.podcastHomePage(listState: LazyListState, onSearch: (String) -> Unit, onOpen: (PodcastShow) -> Unit) {
    item(key = "podcast_search") { PodcastSearchButton(onSearch) }
    item(key = "podcast_heard") { CarryOnRow(listState) }
    item(key = "podcast_mine") { MyShowsRow(listState, onOpen) }
    item(key = "podcast_il") { ChartRow(listState, "podcast_il", heEn("המובילים בישראל", "Top in Israel"), "il", onOpen) }
    item(key = "podcast_us") { ChartRow(listState, "podcast_us", heEn("המובילים בעולם (באנגלית)", "Top worldwide"), "us", onOpen) }
}

@Composable
private fun PodcastSearchButton(onSearch: (String) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Pill(heEn("🔍 חיפוש פודקאסט", "🔍 Search a podcast"), filled = false) { asking = true }
    if (asking) NameDialog(
        title = heEn("חיפוש פודקאסט", "Search a podcast"),
        initial = "",
        placeholder = heEn("שם הפודקאסט או נושא", "A podcast's name or a subject"),
        saveLabel = heEn("🔍 חיפוש", "🔍 Search"),
        imeAction = ImeAction.Search,
        onDismiss = { asking = false },
    ) { query ->
        asking = false
        if (query.isNotBlank()) onSearch(query.trim())
    }
}

/** What loading gave: the answer, or that there was none. */
private sealed interface Loaded<out T> {
    data class Ok<T>(val value: T) : Loaded<T>
    data object Failed : Loaded<Nothing>
}

/** [content] once [load] has answered; a "try again" when it failed. */
@Composable
private fun <T> Loads(key: Any, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var again by remember(key) { mutableIntStateOf(0) }
    val loaded by produceState<Loaded<T>?>(null, key, again) {
        value = null
        value = try {
            Loaded.Ok(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Loaded.Failed
        }
    }
    when (val now = loaded) {
        null -> Note(heEn("טוען…", "Loading…"))
        is Loaded.Ok -> content(now.value)
        Loaded.Failed -> Column {
            Note(heEn("לא הצלחנו לטעון. בדקו את החיבור ונסו שוב.", "Could not load. Check your connection and try again."))
            Pill(heEn("↻ נסו שוב", "↻ Try again"), filled = true) { again++ }
        }
    }
}

/** A titled row. Reaching it with the remote scrolls its title into view too, not only the focused card. */
@Composable
private fun TitledRow(listState: LazyListState, key: String, title: String, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(
        Modifier.onFocusChanged {
            if (it.hasFocus) scope.launch {
                delay(150)
                val index = listState.layoutInfo.visibleItemsInfo.firstOrNull { item -> item.key == key }?.index ?: return@launch
                runCatching { listState.animateScrollToItem(index) }
            }
        },
    ) {
        SectionTitle(title)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun CarryOnRow(listState: LazyListState) {
    val heard by PodcastLibrary.heard.collectAsState()
    val open = heard.filter { !it.done }.take(20)
    if (open.isEmpty()) return
    TitledRow(listState, "podcast_heard", heEn("המשך האזנה", "Carry on listening")) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(open, key = { it.track.id }) { entry ->
                CoverCard(entry.track.title, leftText(entry) ?: entry.track.artist, entry.track.artworkUrl) { playEpisode(entry.track, listOf(entry.track)) }
            }
        }
    }
}

@Composable
private fun MyShowsRow(listState: LazyListState, onOpen: (PodcastShow) -> Unit) {
    val shows by PodcastLibrary.shows.collectAsState()
    if (shows.isEmpty()) return
    TitledRow(listState, "podcast_mine", heEn("הפודקאסטים שלי", "My podcasts")) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(shows, key = { it.id }) { show -> CoverCard(show.title, show.author, show.artworkUrl) { onOpen(show) } }
        }
    }
}

@Composable
private fun ChartRow(listState: LazyListState, key: String, title: String, country: String, onOpen: (PodcastShow) -> Unit) {
    TitledRow(listState, key, title) {
        Loads(country, { PodcastDirectory.chart(country) }) { shows ->
            LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                itemsIndexed(shows, key = { _, show -> show.id }) { i, show ->
                    CoverCard(show.title, show.author, show.artworkUrl, rank = i + 1) { onOpen(show) }
                }
            }
        }
    }
}

@Composable
internal fun PodcastSearchResults(query: String, onOpen: (PodcastShow) -> Unit) {
    Loads(query, { PodcastDirectory.search(query) }) { shows ->
        if (shows.isEmpty()) return@Loads Note(heEn("לא נמצא פודקאסט עבור \"$query\"", "No podcast found for \"$query\""))
        // Nothing could take the remote's focus while it was loading.
        val first = remember { FocusRequester() }
        LaunchedEffect(shows) { runCatching { first.requestFocus() } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shows.forEachIndexed { i, show ->
                ListCard(modifier = if (i == 0) Modifier.focusRequester(first) else Modifier, onClick = { onOpen(show) }) {
                    Artwork(show.artworkUrl, Modifier.size(60.dp), RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(show.title, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(show.author, color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A row of a long list. Sideways goes straight to the bar at the bottom, like in a song list. */
@Composable
private fun ListCard(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val bar = LocalBarFocus.current
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().then(if (bar != null) Modifier.focusProperties { end = bar } else Modifier),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, focusedContainerColor = NuvioTheme.colors.FocusBackground),
        border = focusBorder(shape),
        scale = CardDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp), content = content)
    }
}

@Composable
internal fun PodcastPage(show: PodcastShow) {
    val mine by PodcastLibrary.shows.collectAsState()
    val kept = mine.any { it.id == show.id }
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Artwork(show.artworkUrl, Modifier.size(240.dp), RoundedCornerShape(14.dp))
            if (show.author.isNotBlank()) Text(show.author, color = NuvioTheme.colors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Pill(if (kept) heEn("✓ בפודקאסטים שלי", "✓ In my podcasts") else heEn("＋ לפודקאסטים שלי", "+ My podcasts"), filled = !kept) { PodcastLibrary.toggle(show) }
            Loads(show.id, { PodcastDirectory.episodes(show) }) { episodes ->
                if (episodes.isEmpty()) Note(heEn("אין כרגע פרקים לפודקאסט הזה", "This podcast has no episodes right now")) else EpisodeList(episodes)
            }
        }
    }
}

private const val EPISODES_AT_ONCE = 30

@Composable
private fun EpisodeList(episodes: List<PodcastEpisode>) {
    val heard by PodcastLibrary.heard.collectAsState()
    val player by MusicPlayer.state.collectAsState()
    val tracks = remember(episodes) { episodes.map { it.track } }
    var shown by remember(episodes) { mutableIntStateOf(EPISODES_AT_ONCE) }
    // The first of the episodes that were just added takes the focus of the button that added them.
    val added = remember { FocusRequester() }
    LaunchedEffect(shown) { if (shown > EPISODES_AT_ONCE) runCatching { added.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        episodes.take(shown).forEachIndexed { i, episode ->
            EpisodeRow(
                episode = episode,
                heard = heard.firstOrNull { it.track.sameAs(episode.track) },
                playing = player.current?.sameAs(episode.track) == true,
                modifier = if (i == shown - EPISODES_AT_ONCE) Modifier.focusRequester(added) else Modifier,
            ) { playEpisode(episode.track, tracks) }
        }
        if (shown < episodes.size) Pill(heEn("עוד פרקים", "More episodes"), filled = false) { shown += EPISODES_AT_ONCE }
    }
}

@Composable
private fun EpisodeRow(episode: PodcastEpisode, heard: PodcastHeard?, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val done = heard?.done == true
    ListCard(modifier, onClick) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                (if (playing) "♫ " else "") + episode.track.title,
                color = if (playing) MusicPink else if (done) NuvioTheme.colors.TextTertiary else NuvioTheme.colors.TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.summary.isNotEmpty()) {
                Text(episode.summary, color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(episodeLine(episode, heard), color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            if (heard != null && !done && heard.durationMs > 0) ThinProgress(heard.positionMs, heard.durationMs)
        }
        Spacer(Modifier.width(14.dp))
        Text(if (done) "✓" else "▶", color = if (done) NuvioTheme.colors.TextTertiary else MusicPink, fontSize = 20.sp)
    }
}

@Composable
private fun ThinProgress(positionMs: Long, durationMs: Long) {
    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.1f))) {
        Box(Modifier.fillMaxWidth((positionMs.toFloat() / durationMs).coerceIn(0f, 1f)).height(3.dp).background(MusicPink))
    }
}

/** The mark keeps the sign on the number's left in Hebrew too. */
private const val BACK_15 = "\u200E−15"
private const val ON_30 = "\u200E+30"

/** The small player's buttons while an episode plays. */
@Composable
internal fun EpisodeControls(state: MusicPlayerState) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(BACK_15, filled = false) { MusicPlayer.skip(-MusicPlayer.SKIP_BACK_MS) }
        Pill(playSign(state), filled = true) { MusicPlayer.togglePlay() }
        Pill(ON_30, filled = false) { MusicPlayer.skip(MusicPlayer.SKIP_ON_MS) }
    }
}

private fun playSign(state: MusicPlayerState) = when {
    state.isLoading -> "⏳"
    state.isPlaying -> "⏸"
    else -> "▶"
}

/** An episode is playing: skips of seconds and a speed, and nothing of the songs' buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EpisodePlayingPage(state: MusicPlayerState, listState: LazyListState, playFocus: FocusRequester, onOpen: (PodcastShow) -> Unit) {
    val track = state.current ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val coverShape = RoundedCornerShape(24.dp)
    val speed by PodcastLibrary.speed.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            modifier = Modifier.padding(top = 8.dp).onFocusChanged {
                // Coming back up from the next episodes shows the cover and the title again.
                if (it.hasFocus) scope.launch {
                    delay(150)
                    runCatching { listState.animateScrollToItem(0) }
                }
            },
        ) {
            Artwork(track.artworkUrl, Modifier.size(250.dp).shadow(30.dp, coverShape), coverShape)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(heEn("פודקאסט · מתנגן עכשיו", "Podcast · Now playing"), color = Color.White.copy(alpha = 0.65f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(track.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 28.sp, lineHeight = 33.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.85f), fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxWidth(progress).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White))
                }
                Row(Modifier.fillMaxWidth()) {
                    Text(formatTime(state.positionMs), color = Color.White.copy(alpha = 0.7f))
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(state.durationMs), color = Color.White.copy(alpha = 0.7f))
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    RoundButton(towards("⏮", "⏭"), 48.dp) { MusicPlayer.previous() }
                    RoundButton(BACK_15, 58.dp) { MusicPlayer.skip(-MusicPlayer.SKIP_BACK_MS) }
                    RoundButton(playSign(state), 72.dp, main = true, modifier = Modifier.focusRequester(playFocus)) { MusicPlayer.togglePlay() }
                    RoundButton(ON_30, 58.dp) { MusicPlayer.skip(MusicPlayer.SKIP_ON_MS) }
                    RoundButton(towards("⏭", "⏮"), 48.dp) { MusicPlayer.next() }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    Pill(heEn("מהירות ${speedText(speed)}", "Speed ${speedText(speed)}"), filled = speed != 1f) {
                        val all = PodcastLibrary.SPEEDS
                        MusicPlayer.setPodcastSpeed(all[(all.indexOf(speed) + 1) % all.size])
                    }
                    Pill(heEn("🎙️ כל הפרקים", "🎙️ All episodes"), filled = false) {
                        scope.launch {
                            val show = showOf(track)
                            if (show != null) onOpen(show)
                            else Toast.makeText(context, heEn("לא הצלחנו לפתוח את הפודקאסט", "Could not open the podcast"), Toast.LENGTH_SHORT).show()
                        }
                    }
                    Pill(heEn("⏹ עצירה", "⏹ Stop"), filled = false) { MusicPlayer.stop() }
                }
                state.error?.let { Text(it, color = NuvioTheme.colors.Error) }
            }
        }
        if (state.hasNext) {
            val first = state.index + 1
            Column {
                SectionTitle(heEn("הפרקים הבאים", "Next episodes"))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items((state.queue.size - first).coerceAtMost(20)) { n ->
                        val next = state.queue.getOrNull(first + n) ?: return@items
                        CoverCard(next.title, next.artist, next.artworkUrl) {
                            MusicPlayer.jumpTo(first + n)
                            runCatching { playFocus.requestFocus() }
                        }
                    }
                }
            }
        }
    }
}
