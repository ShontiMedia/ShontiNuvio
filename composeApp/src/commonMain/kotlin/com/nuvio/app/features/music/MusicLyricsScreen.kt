package com.nuvio.app.features.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.shonti.heEn
import kotlinx.coroutines.delay

/** A line lights up a little early: the eye needs a moment, and the position is read twice a second. */
private const val LINE_LEAD_MS = 300L
/** After scrolling by hand the lines go back to following the song. */
private const val BROWSE_MS = 5_000L
private val LyricsPink = Color(0xFFE5446D)
private val TranslationPink = Color(0xFFFFB3C7)

/**
 * The song's words, full screen: the line being sung stands out and the page follows it; a tap on a line goes to it
 * in the song. The next song brings its own words.
 */
@Composable
internal fun MusicLyricsWindow(state: MusicPlayerState, onClose: () -> Unit) {
    val track = state.current
    if (track == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val song = "${track.addonBase}/${track.id}"
    var found by remember(song) { mutableStateOf<MusicLyricsClient.Found?>(null) }
    var attempt by remember(song) { mutableIntStateOf(0) }
    var language by remember { mutableStateOf(MusicLyricsClient.language) }
    var translated by remember(song, language) { mutableStateOf<MusicLyricsClient.Translated?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val lyrics = (found as? MusicLyricsClient.Found.Lyrics)?.lyrics

    LaunchedEffect(song, attempt) {
        found = null
        found = MusicLyricsClient.find(track)
    }
    LaunchedEffect(song, lyrics, language) {
        val lang = language ?: return@LaunchedEffect
        if (lyrics != null) translated = MusicLyricsClient.translate(track, lyrics, lang)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF120B1E)).systemBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, heEn("סגירה", "Close"), tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = MusicPlayer::togglePlay) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, heEn("ניגון", "Play"), tint = Color.White)
                }
                IconButton(onClick = { choosing = true }) {
                    Icon(Icons.Rounded.Translate, heEn("תרגום המילים", "Translate the lyrics"), tint = if (language != null) LyricsPink else Color.White)
                }
            }
            if (lyrics != null && language != null) translationNote(translated)?.let {
                Hint(it, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    found == null -> CircularProgressIndicator(color = LyricsPink)
                    lyrics != null -> Words(
                        song = song,
                        lyrics = lyrics,
                        translation = (translated as? MusicLyricsClient.Translated.Lines)?.byText.orEmpty(),
                        state = state,
                    )
                    found == MusicLyricsClient.Found.None -> Hint(heEn("לא נמצאו מילים לשיר הזה", "No lyrics found for this song"))
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Hint(heEn("לא הצלחנו לטעון את המילים", "The lyrics could not be loaded"))
                        TextButton(onClick = { attempt++ }) { Text(heEn("לנסות שוב", "Try again"), color = LyricsPink) }
                    }
                }
            }
        }
        if (choosing) {
            LanguagePicker(
                current = language,
                onPick = {
                    MusicLyricsClient.language = it
                    language = it
                    choosing = false
                },
                onDismiss = { choosing = false },
            )
        }
    }
}

@Composable
private fun Words(song: String, lyrics: SongLyrics, translation: Map<String, String>, state: MusicPlayerState) {
    val listState = remember(song) { LazyListState() }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var browsing by remember(song) { mutableStateOf(false) }
    val timed = lyrics.timedFor(state.durationMs)
    val now = if (timed) MusicLyrics.lineAt(lyrics.lines, state.positionMs + LINE_LEAD_MS) else -1

    LaunchedEffect(dragged) {
        if (dragged) {
            browsing = true
        } else if (browsing) {
            delay(BROWSE_MS)
            browsing = false
        }
    }
    LaunchedEffect(now, browsing, translation) {
        if (now < 0 || browsing) return@LaunchedEffect
        // the line being sung stays about a third of the way down
        listState.animateScrollToItem(now, -listState.layoutInfo.viewportSize.height / 3)
    }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(if (translation.isEmpty()) 12.dp else 18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(lyrics.lines) { i, line ->
            val bright = !timed || i == now
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().clickable(enabled = timed) {
                    line.atMs?.let(MusicPlayer::seekTo)
                    browsing = false
                },
            ) {
                Text(
                    line.text.ifEmpty { if (timed) "♪" else "" },
                    color = Color.White.copy(alpha = if (bright) 1f else 0.45f),
                    fontWeight = if (timed && bright) FontWeight.Bold else FontWeight.Medium,
                    style = LineStyle.copy(fontSize = 22.sp, lineHeight = 29.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
                translation[line.text]?.let {
                    Text(
                        it,
                        color = TranslationPink.copy(alpha = if (bright) 1f else 0.5f),
                        style = LineStyle.copy(fontSize = 17.sp, lineHeight = 23.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** Each line in its own direction: Hebrew words and an English song meet on one page. */
private val LineStyle = TextStyle(textAlign = TextAlign.Center, textDirection = TextDirection.Content)

@Composable
private fun LanguagePicker(current: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val choices = listOf<Pair<String?, String>>(null to heEn("בלי תרגום", "No translation")) + MusicLyricsClient.LANGUAGES
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heEn("לאיזו שפה לתרגם את המילים?", "Which language to translate to?")) },
        text = {
            Column {
                Text(
                    heEn("התרגום רץ רק על מפתח ה-Gemini שלכם.", "The translation runs only on your own Gemini key."),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(choices) { (code, name) ->
                        Text(
                            name,
                            color = if (code == current) LyricsPink else Color.Unspecified,
                            fontWeight = if (code == current) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(code) }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(heEn("ביטול", "Cancel")) } },
    )
}

/** What to say about the translation; null when it is on the page. */
private fun translationNote(translated: MusicLyricsClient.Translated?): String? = when (translated) {
    null -> heEn("התרגום בדרך…", "Translating…")
    is MusicLyricsClient.Translated.Lines -> null
    MusicLyricsClient.Translated.SameLanguage -> heEn("השיר כבר בשפה הזו", "The song is already in this language")
    MusicLyricsClient.Translated.NoKey -> heEn("לתרגום צריך לחבר מפתח Gemini משלכם, בהגדרות של ShontiNuvio", "To translate, link your own Gemini key in the ShontiNuvio settings")
    MusicLyricsClient.Translated.KeyInvalid -> heEn("מפתח ה-Gemini שלכם לא תקף. חברו אותו מחדש בהגדרות", "Your Gemini key is not valid. Link it again in Settings")
    MusicLyricsClient.Translated.Quota -> heEn("המכסה של מפתח ה-Gemini שלכם נגמרה לעכשיו", "Your Gemini key's quota is used up for now")
    MusicLyricsClient.Translated.Failed -> heEn("התרגום לא הצליח הפעם", "The translation did not work this time")
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}
