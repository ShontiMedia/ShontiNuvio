package com.nuvio.tv.shonti.queue

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme

/** Place once next to the NavHost: opens the sources screen of each queue item that starts. */
@Composable
fun ShontiPlayQueueNavigator(navController: NavHostController) {
    LaunchedEffect(navController) {
        ShontiPlayQueue.launches.collect { e ->
            val route = Screen.Stream.createRoute(
                videoId = e.videoId,
                contentType = e.type,
                title = e.title,
                poster = e.poster,
                backdrop = e.backdrop,
                logo = e.logo,
                season = e.season,
                episode = e.episode,
                episodeName = e.episodeTitle,
                year = e.year,
                contentId = e.contentId,
                contentName = e.title,
                contentLanguage = e.contentLanguage,
            )
            val fromPlayer = navController.currentDestination?.route?.startsWith("player/") == true
            runCatching {
                navController.navigate(route) {
                    if (fromPlayer) popUpTo(Screen.Player.route) { inclusive = true }
                }
            }
        }
    }
}

/**
 * The series the details screen is showing, so the episode menu (hold OK on an episode) can queue
 * that episode. Set by the details screen while it is on screen.
 */
data class QueueParent(
    val type: String,
    val contentId: String,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val year: String?,
    val contentLanguage: String?,
)

object ShontiQueueParent {
    @Volatile var current: QueueParent? = null
}

private fun toastAdded(context: android.content.Context, ok: Boolean, next: Boolean) {
    val text = when {
        !ok -> heEn("התור מלא", "The queue is full")
        next -> heEn("יתנגן הבא בתור", "Will play next")
        else -> heEn("נוסף לתור הצפייה", "Added to the queue")
    }
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}

/** Episode menu labels + actions, used by EpisodeOptionsOverlay. Null when no series is known. */
fun episodeQueueActions(
    context: android.content.Context,
    video: com.nuvio.tv.domain.model.Video,
): List<Pair<String, () -> Unit>> {
    val parent = ShontiQueueParent.current ?: return emptyList()
    fun entry() = QueueEntry(
        type = parent.type,
        contentId = parent.contentId,
        videoId = video.id,
        title = parent.title,
        poster = video.thumbnail ?: parent.poster,
        backdrop = parent.backdrop,
        logo = parent.logo,
        season = video.season,
        episode = video.episode,
        episodeTitle = video.title,
        year = parent.year,
        contentLanguage = parent.contentLanguage,
    )
    return listOf(
        heEn("⏭ נגן הבא", "⏭ Play next") to { toastAdded(context, ShontiPlayQueue.add(context, entry(), next = true), true) },
        heEn("➕ הוסף לתור", "➕ Add to queue") to { toastAdded(context, ShontiPlayQueue.add(context, entry(), next = false), false) },
    )
}

/** "Play next" / "Add to queue" in the hold-OK poster menu (movies). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ShontiQueuePosterActions(target: MetaPreview, onCloseMenu: () -> Unit) {
    if (isSeriesLikeType(target.apiType)) return
    val context = LocalContext.current
    val entry = remember(target.id) {
        QueueEntry(
            type = target.apiType,
            contentId = target.id,
            videoId = target.id,
            title = target.name,
            poster = target.poster,
            backdrop = target.background,
            logo = target.logo,
            year = target.releaseInfo,
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(true to heEn("⏭ נגן הבא", "⏭ Play next"), false to heEn("➕ הוסף לתור", "➕ Add to queue")).forEach { (next, label) ->
            Button(
                onClick = {
                    toastAdded(context, ShontiPlayQueue.add(context, entry.copy(id = java.util.UUID.randomUUID().toString()), next), next)
                    onCloseMenu()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Library button: "▶ Queue (N)", opens the queue list. Hidden while the queue is empty. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ShontiPlayQueueButton() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { ShontiPlayQueue.ensureLoaded(context) }
    val entries by ShontiPlayQueue.entries.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (entries.isEmpty() && !open) return
    Button(
        onClick = { open = true },
        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
    ) { Text(heEn("▶ תור צפייה (${entries.size})", "▶ Queue (${entries.size})")) }
    if (open) ShontiPlayQueueDialog(onDismiss = { open = false })
}

private fun QueueEntry.label(): String = if (isEpisode) {
    "$title · " + heEn("ע$season פ$episode", "S${season}E$episode") + (episodeTitle?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
} else title

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ShontiPlayQueueDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val entries by ShontiPlayQueue.entries.collectAsState()
    val parked by ShontiPlayQueue.parked.collectAsState()
    val first = remember { FocusRequester() }
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val cardColors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)

    NuvioDialog(
        onDismiss = onDismiss,
        title = heEn("תור צפייה", "Playback queue"),
        subtitle = if (entries.isEmpty()) heEn("התור ריק", "The queue is empty")
        else heEn("כשסרטון נגמר, הפריט הבא בתור מתחיל לבד. יציאה מהנגן עוצרת את התור.",
            "When a video ends, the next item starts on its own. Leaving the player pauses the queue."),
        width = 620.dp,
    ) {
        if (entries.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { ShontiPlayQueue.start(context); onDismiss() },
                    modifier = Modifier.weight(1f).focusRequester(first),
                    colors = cardColors
                ) { Text(if (parked) heEn("▶ המשך תור", "▶ Resume queue") else heEn("▶ התחל תור", "▶ Start queue")) }
                Button(onClick = { ShontiPlayQueue.clear(context) }, modifier = Modifier.weight(1f), colors = cardColors) {
                    Text(heEn("🗑 נקה תור", "🗑 Clear queue"))
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp).weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(entries, key = { _, e -> e.id }) { index, e ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { selected = if (selected == e.id) null else e.id },
                        modifier = Modifier.fillMaxWidth(),
                        colors = cardColors
                    ) {
                        Text("${index + 1}.  " + e.label(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (selected == e.id) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(onClick = { ShontiPlayQueue.playNow(context, e.id); onDismiss() }, colors = cardColors) {
                                Text(heEn("נגן עכשיו", "Play now"), style = MaterialTheme.typography.labelLarge)
                            }
                            if (index > 0) Button(onClick = { ShontiPlayQueue.move(context, e.id, -1) }, colors = cardColors) {
                                Text(heEn("▲ למעלה", "▲ Up"), style = MaterialTheme.typography.labelLarge)
                            }
                            if (index < entries.lastIndex) Button(onClick = { ShontiPlayQueue.move(context, e.id, 1) }, colors = cardColors) {
                                Text(heEn("▼ למטה", "▼ Down"), style = MaterialTheme.typography.labelLarge)
                            }
                            Button(onClick = { ShontiPlayQueue.remove(context, e.id); selected = null }, colors = cardColors) {
                                Text(heEn("הסר", "Remove"), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}
