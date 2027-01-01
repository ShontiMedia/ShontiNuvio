package com.nuvio.app.features.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.shonti.heEn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The podcasts half of the music screen: its own search, shows and "carry on listening", apart from the songs. */
internal fun LazyListScope.podcastHomePage(onSearch: (String) -> Unit, onOpen: (PodcastShow) -> Unit) {
    item(key = "podcast_search") { SearchBox(heEn("חיפוש פודקאסט", "Search a podcast"), onSearch) }
    item(key = "podcast_heard") { CarryOnRow() }
    item(key = "podcast_mine") { MyShowsRow(onOpen) }
    item(key = "podcast_il") { ChartRow(heEn("המובילים בישראל", "Top in Israel"), "il", onOpen) }
    item(key = "podcast_world") { ChartRow(heEn("המובילים בעולם (באנגלית)", "Top worldwide"), "us", onOpen) }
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
        null -> Loading()
        is Loaded.Ok -> content(now.value)
        Loaded.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Note(heEn("לא הצלחנו לטעון. בדקו את החיבור ונסו שוב.", "Could not load. Check your connection and try again."))
            Pill(heEn("↻ נסו שוב", "↻ Try again"), filled = false) { again++ }
        }
    }
}

@Composable
private fun CarryOnRow() {
    val heard by PodcastLibrary.heard.collectAsState()
    val open = heard.filter { !it.done }.take(20)
    if (open.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(heEn("המשך האזנה", "Carry on listening"))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(open, key = { it.track.id }) { entry ->
                CoverCard(entry.track.title, leftText(entry) ?: entry.track.artist, entry.track.artworkUrl) { playEpisode(entry.track, listOf(entry.track)) }
            }
        }
    }
}

@Composable
private fun MyShowsRow(onOpen: (PodcastShow) -> Unit) {
    val shows by PodcastLibrary.shows.collectAsState()
    if (shows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(heEn("הפודקאסטים שלי", "My podcasts"))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shows, key = { it.id }) { show -> CoverCard(show.title, show.author, show.artworkUrl) { onOpen(show) } }
        }
    }
}

@Composable
private fun ChartRow(title: String, country: String, onOpen: (PodcastShow) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        Loads(country, { PodcastDirectory.chart(country) }) { shows ->
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(shows, key = { _, show -> show.id }) { i, show ->
                    CoverCard(show.title, show.author, show.artworkUrl, rank = i + 1) { onOpen(show) }
                }
            }
        }
    }
}

@Composable
internal fun PodcastSearchResults(query: String, onOpen: (PodcastShow) -> Unit) {
    val tokens = MaterialTheme.nuvio
    Loads(query, { PodcastDirectory.search(query) }) { shows ->
        if (shows.isEmpty()) Note(heEn("לא נמצא פודקאסט עבור \"$query\"", "No podcast found for \"$query\""))
        Column {
            shows.forEach { show ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(show) }.padding(vertical = 6.dp, horizontal = 4.dp),
                ) {
                    Artwork(show.artworkUrl, Modifier.size(56.dp), corner = 8)
                    Column(Modifier.weight(1f)) {
                        Text(show.title, color = tokens.colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(show.author, color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PodcastPage(show: PodcastShow) {
    val tokens = MaterialTheme.nuvio
    val mine by PodcastLibrary.shows.collectAsState()
    val kept = mine.any { it.id == show.id }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Artwork(show.artworkUrl, Modifier.size(112.dp), corner = 14)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(show.author, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Pill(if (kept) heEn("✓ בפודקאסטים שלי", "✓ In my podcasts") else heEn("＋ לפודקאסטים שלי", "+ My podcasts"), filled = !kept) { PodcastLibrary.toggle(show) }
            }
        }
        Loads(show.id, { PodcastDirectory.episodes(show) }) { episodes ->
            if (episodes.isEmpty()) Note(heEn("אין כרגע פרקים לפודקאסט הזה", "This podcast has no episodes right now")) else EpisodeList(episodes)
        }
    }
}

@Composable
private fun EpisodeList(episodes: List<PodcastEpisode>) {
    val heard by PodcastLibrary.heard.collectAsState()
    val player by MusicPlayer.state.collectAsState()
    val tracks = remember(episodes) { episodes.map { it.track } }
    var shown by remember(episodes) { mutableIntStateOf(EPISODES_AT_ONCE) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        episodes.take(shown).forEach { episode ->
            EpisodeRow(
                episode = episode,
                heard = heard.firstOrNull { it.track.sameAs(episode.track) },
                playing = player.current?.sameAs(episode.track) == true,
            ) { playEpisode(episode.track, tracks) }
        }
        if (shown < episodes.size) Pill(heEn("עוד פרקים", "More episodes"), filled = false) { shown += EPISODES_AT_ONCE }
    }
}

private const val EPISODES_AT_ONCE = 30

@Composable
private fun EpisodeRow(episode: PodcastEpisode, heard: PodcastHeard?, playing: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                episode.track.title,
                color = if (playing) MusicPink else if (heard?.done == true) tokens.colors.textMuted else tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.summary.isNotEmpty()) {
                Text(episode.summary, color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(episodeLine(episode, heard), color = tokens.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            if (heard != null && !heard.done && heard.durationMs > 0) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(tokens.colors.borderSubtle)) {
                    Box(Modifier.fillMaxWidth((heard.positionMs.toFloat() / heard.durationMs).coerceIn(0f, 1f)).height(2.dp).background(MusicPink))
                }
            }
        }
        if (heard?.done == true) {
            Icon(Icons.Rounded.CheckCircle, heEn("נשמע עד הסוף", "Heard to the end"), tint = tokens.colors.textMuted, modifier = Modifier.size(24.dp))
        } else {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = MusicPink, modifier = Modifier.size(28.dp))
        }
    }
}

/** An episode is playing: skips of seconds and a speed, and nothing of the songs' buttons. */
@Composable
internal fun EpisodePlayingPage(state: MusicPlayerState, onOpen: (PodcastShow) -> Unit) {
    val track = state.current ?: return
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(track.artworkUrl, Modifier.fillMaxWidth(0.82f).aspectRatio(1f), corner = 18)
        Column(Modifier.fillMaxWidth()) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = tokens.colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                track.artist,
                color = MusicPink,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                    scope.launch {
                        val show = showOf(track)
                        if (show != null) onOpen(show) else NuvioToastController.show(heEn("לא הצלחנו לפתוח את הפודקאסט", "Could not open the podcast"))
                    }
                }.padding(vertical = 4.dp),
            )
        }
        val duration = state.durationMs.coerceAtLeast(1)
        var dragging by remember { mutableStateOf<Float?>(null) }
        Column(Modifier.fillMaxWidth()) {
            Slider(
                value = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { MusicPlayer.seekTo((it * duration).toLong()) }
                    dragging = null
                },
                enabled = !state.isLoading,
                colors = SliderDefaults.colors(thumbColor = MusicPink, activeTrackColor = MusicPink),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(dragging?.let { (it * duration).toLong() } ?: state.positionMs), color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(formatTime(state.durationMs), color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = MusicPlayer::previous, enabled = state.hasPrevious) {
                Icon(Icons.Rounded.SkipPrevious, heEn("הפרק הקודם", "Previous episode"), tint = if (state.hasPrevious) tokens.colors.textSecondary else tokens.colors.borderSubtle)
            }
            SkipButton(-MusicPlayer.SKIP_BACK_MS, size = 34.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(68.dp).clip(CircleShape).background(MusicPink).clickable(onClick = MusicPlayer::togglePlay),
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
                } else {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, heEn("ניגון", "Play"), tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
            SkipButton(MusicPlayer.SKIP_ON_MS, size = 34.dp)
            IconButton(onClick = MusicPlayer::next, enabled = state.hasNext) {
                Icon(Icons.Rounded.SkipNext, heEn("הפרק הבא", "Next episode"), tint = if (state.hasNext) tokens.colors.textSecondary else tokens.colors.borderSubtle)
            }
        }
        state.error?.let { Text(it, color = tokens.colors.danger, style = MaterialTheme.typography.bodySmall) }
        val speed by PodcastLibrary.speed.collectAsState()
        SectionTitle(heEn("מהירות", "Speed"))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PodcastLibrary.SPEEDS) { one ->
                Pill(speedText(one), filled = one == speed) { MusicPlayer.setPodcastSpeed(one) }
            }
        }
        if (state.hasNext) {
            SectionTitle(heEn("הפרקים הבאים", "Next episodes"), Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth()) {
                state.queue.withIndex().drop(state.index + 1).take(10).forEach { (i, next) ->
                    Text(
                        next.title,
                        color = tokens.colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { MusicPlayer.jumpTo(i) }.padding(vertical = 10.dp, horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** [byMs] on, or back when it is negative. */
@Composable
internal fun SkipButton(byMs: Long, size: Dp) {
    val tint = MaterialTheme.nuvio.colors.textPrimary
    IconButton(onClick = { MusicPlayer.skip(byMs) }) {
        if (byMs > 0) {
            Icon(Icons.Rounded.Forward30, heEn("30 שניות קדימה", "30 seconds on"), tint = tint, modifier = Modifier.size(size))
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Replay, heEn("15 שניות אחורה", "15 seconds back"), tint = tint, modifier = Modifier.size(size))
                Text("15", color = tint, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}
