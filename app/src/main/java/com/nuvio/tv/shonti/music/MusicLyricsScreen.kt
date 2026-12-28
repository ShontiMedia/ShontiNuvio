@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.shonti.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A line lights up a little early: the eye needs a moment, and the position is read twice a second. */
private const val LINE_LEAD_MS = 300L
/** After scrolling by hand the lines go back to following the song. */
private const val BROWSE_MS = 6_000L

/**
 * The song's words, full screen (🎤 on the player): the line being sung stands out and the page follows it. Up and
 * down scroll the words, sideways goes to the buttons. The next song brings its own words.
 */
@Composable
internal fun MusicLyricsScreen(state: MusicPlayerState, onClose: () -> Unit) {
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
    val languageFocus = remember { FocusRequester() }

    LaunchedEffect(song, attempt) {
        found = null
        found = MusicLyricsClient.find(track)
    }
    LaunchedEffect(song, lyrics, language) {
        val lang = language ?: return@LaunchedEffect
        if (lyrics != null) translated = MusicLyricsClient.translate(track, lyrics, lang)
    }
    LaunchedEffect(Unit) {
        delay(150)
        runCatching { languageFocus.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF120B1E))
            .onPreviewKeyEvent { e ->
                // Closes on key up and eats both halves, like the clip: else the music page underneath goes back too.
                if (e.key != Key.Back) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp) {
                    if (choosing) {
                        choosing = false
                        runCatching { languageFocus.requestFocus() }
                    } else {
                        onClose()
                    }
                }
                true
            },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(36.dp),
            modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 32.dp),
        ) {
            Column(Modifier.width(250.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Artwork(track.artworkUrl, Modifier.size(150.dp), RoundedCornerShape(18.dp))
                Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.75f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val name = MusicLyricsClient.LANGUAGES.firstOrNull { it.first == language }?.second
                Pill(
                    if (name == null) heEn("🌐 תרגום", "🌐 Translate") else "🌐 $name",
                    filled = name != null,
                    modifier = Modifier.focusRequester(languageFocus),
                ) { choosing = !choosing }
                Pill(if (state.isPlaying) heEn("⏸ השהיה", "⏸ Pause") else heEn("▶ ניגון", "▶ Play"), filled = false) { MusicPlayer.togglePlay() }
                Pill(heEn("✕ סגירה", "✕ Close"), filled = false, onClick = onClose)
                if (lyrics != null && language != null) translationNote(translated)?.let { Hint(it) }
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                when {
                    choosing -> Languages(language) { picked ->
                        MusicLyricsClient.language = picked
                        language = picked
                        choosing = false
                        runCatching { languageFocus.requestFocus() }
                    }
                    found == null -> Hint(heEn("מחפשים את מילות השיר…", "Looking for the lyrics…"))
                    lyrics != null -> Words(
                        song = song,
                        lyrics = lyrics,
                        translation = (translated as? MusicLyricsClient.Translated.Lines)?.byText.orEmpty(),
                        state = state,
                    )
                    found == MusicLyricsClient.Found.None -> Hint(heEn("לא נמצאו מילים לשיר הזה", "No lyrics found for this song"))
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Hint(heEn("לא הצלחנו לטעון את המילים", "The lyrics could not be loaded"))
                        Pill(heEn("לנסות שוב", "Try again"), filled = true) {
                            runCatching { languageFocus.requestFocus() }
                            attempt++
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Words(
    song: String,
    lyrics: SongLyrics,
    translation: Map<String, String>,
    state: MusicPlayerState,
) {
    val listState = remember(song) { LazyListState() }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var browse by remember(song) { mutableIntStateOf(0) }
    var browsing by remember(song) { mutableStateOf(false) }
    val timed = lyrics.timedFor(state.durationMs)
    val now = if (timed) MusicLyrics.lineAt(lyrics.lines, state.positionMs + LINE_LEAD_MS) else -1

    LaunchedEffect(browse) {
        if (browse == 0) return@LaunchedEffect
        browsing = true
        delay(BROWSE_MS)
        browsing = false
    }
    LaunchedEffect(now, browsing, translation) {
        if (now < 0 || browsing) return@LaunchedEffect
        // the line being sung stays about a third of the way down
        listState.animateScrollToItem(now, -listState.layoutInfo.viewportSize.height / 3)
    }
    fun scroll(by: Float) {
        browse++
        scope.launch { listState.animateScrollBy(by * listState.layoutInfo.viewportSize.height) }
    }

    val shape = RoundedCornerShape(20.dp)
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(if (translation.isEmpty()) 12.dp else 18.dp),
        contentPadding = PaddingValues(vertical = 24.dp),
        modifier = Modifier
            .fillMaxSize()
            .border(2.dp, if (focused) Color.White.copy(alpha = 0.5f) else Color.Transparent, shape)
            .padding(horizontal = 20.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    // at either end the key is let go, so the remote is never stuck here
                    Key.DirectionDown -> listState.canScrollForward.also { if (it) scroll(0.4f) }
                    Key.DirectionUp -> listState.canScrollBackward.also { if (it) scroll(-0.4f) }
                    Key.DirectionCenter, Key.Enter -> { MusicPlayer.togglePlay(); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        itemsIndexed(lyrics.lines) { i, line ->
            val bright = !timed || i == now
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    line.text.ifEmpty { if (timed) "♪" else "" },
                    color = Color.White.copy(alpha = if (bright) 1f else 0.45f),
                    fontWeight = if (timed && bright) FontWeight.Bold else FontWeight.Medium,
                    style = LineStyle.copy(fontSize = 25.sp, lineHeight = 32.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
                translation[line.text]?.let {
                    Text(
                        it,
                        color = Color(0xFFFFB3C7).copy(alpha = if (bright) 1f else 0.5f),
                        style = LineStyle.copy(fontSize = 19.sp, lineHeight = 25.sp),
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
private fun Languages(current: String?, onPick: (String?) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { first.requestFocus() }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(heEn("לאיזו שפה לתרגם את המילים?", "Which language to translate to?"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
        Hint(heEn("התרגום רץ רק על מפתח ה-Gemini שלכם.", "The translation runs only on your own Gemini key."))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill(heEn("בלי תרגום", "No translation"), filled = current == null, modifier = if (current == null) Modifier.focusRequester(first) else Modifier) { onPick(null) }
            MusicLyricsClient.LANGUAGES.forEach { (code, name) ->
                Pill(name, filled = code == current, modifier = if (code == current) Modifier.focusRequester(first) else Modifier) { onPick(code) }
            }
        }
    }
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
private fun Hint(text: String) {
    Text(text, color = NuvioTheme.colors.TextSecondary, fontSize = 16.sp)
}
