package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.player.embeddedsubs.EmbeddedTrackPicker
import com.nuvio.app.features.player.embeddedsubs.MatroskaTextTrackReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.nuvio.app.shonti.heEn

/**
 * ShontiNuvio (same as the TV app's ShontiEmbeddedSubsTranslation): when a title has no Hebrew subtitle yet, the
 * English (or other) subtitle track inside the video file is read with small range reads (MatroskaTextTrackReader,
 * never the video itself) and sent to shonti-nuvio.dev, where our usual engine translates it to Hebrew. When it is
 * ready, the Shonti Hebrew track on screen is loaded again. Direct HTTP files only (not torrents, not live TV).
 *
 * Free track (our track's URL goes through /hebsubs/existing/): nothing new is translated unless the viewer linked their
 * own Gemini key (/existing/u/<token>/); then the track and the instant mode run on that key only (owner 2026-12-04).
 */
internal object ShontiEmbeddedSubs {
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/embedded"
    const val START_DELAY_MS = 10_000L
    const val READ_TIMEOUT_MS = 5 * 60_000L
    /** How often the live status line asks the server while a Hebrew subtitle is being prepared. */
    const val STATUS_EVERY_MS = 20_000L
    /** The status line stops asking after this long (a stuck job should not poll for the whole film). */
    const val STATUS_MAX_MS = 60 * 60_000L

    /** Titles tried in this app run (one try per title: the server keeps the result for everyone). */
    val attempted = mutableSetOf<String>()

    /** Titles whose embedded track this app sent, so the "ready" notice is shown even when another track is on. */
    val sent = mutableSetOf<String>()

    /** The live line on screen while our Hebrew subtitle is being prepared ("בתרגום: 62%"), null when hidden. */
    val statusLine = MutableStateFlow<String?>(null)

    data class Status(val ready: Boolean, val label: String?)

    /** One instant-mode line on screen. */
    data class QuickCue(val startMs: Long, val endMs: Long, val text: String)

    /** Instant-mode Hebrew lines so far, sorted by time; empty when instant mode is off. */
    val quickCues = MutableStateFlow<List<QuickCue>>(emptyList())

    /** Lines per instant-mode request: one translation batch on the server, about 5 seconds. */
    const val QUICK_BLOCK = 40
    /** The first request takes this many blocks at once (120 lines, three batches in parallel, 10-15 seconds). */
    const val QUICK_FIRST_BLOCKS = 3
    /** Source lines before a request, sent as context (the full run shows the same number to each batch). */
    const val QUICK_BEFORE = 5
    /** Playback waits at most this long for the first Hebrew lines (owner 2026-12-04: pause with a way to skip). */
    const val QUICK_WAIT_MS = 12_000L

    /** The "preparing" line while playback waits for the first Hebrew lines; shown instead of [statusLine]. */
    val preparingLine = MutableStateFlow<String?>(null)
    /** Instant mode translates this far ahead of the viewer. */
    const val QUICK_LOOKAHEAD_MS = 6 * 60_000L

    sealed class Quick {
        data class Lines(val lines: List<String>) : Quick()
        object Ready : Quick()
        object Stop : Quick()
    }

    /** Asks for the Hebrew of [lines] right away. Null on a network error (try again). */
    suspend fun quick(title: Title, lang: String, lines: List<String>, before: List<String>, mode: Mode): Quick? = runCatching {
        val body = buildJsonObject {
            put("key", title.key)
            put("lang", lang)
            put("lines", kotlinx.serialization.json.JsonArray(lines.map { JsonPrimitive(it) }))
            put("before", kotlinx.serialization.json.JsonArray(before.map { JsonPrimitive(it) }))
            mode.token?.let { put("token", it) }
        }.toString()
        val r = httpRequestRaw(
            method = "POST",
            url = "https://shonti-nuvio.dev/api/public/hebsubs/quick",
            headers = mapOf("Content-Type" to "application/json"),
            body = body,
        )
        if (r.status == 429) return@runCatching Quick.Stop
        if (r.status !in 200..299) return@runCatching null
        val json = Json.parseToJsonElement(r.body).jsonObject
        when (json["status"]?.jsonPrimitive?.contentOrNull) {
            "ok" -> {
                val arr = json["lines"] as? kotlinx.serialization.json.JsonArray ?: return@runCatching null
                Quick.Lines(arr.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() })
            }
            "ready" -> Quick.Ready
            else -> Quick.Stop
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()

    /** Subtitle markup the reader may leave in (ASS overrides, HTML tags) is not shown. */
    fun plain(text: String): String = text
        .replace(Regex("\\{[^}]*\\}"), "")
        .replace(Regex("<[^>]+>"), "")
        .replace("\\N", "\n").replace("\\n", "\n")
        .trim()


    data class Title(val imdbId: String, val kind: String, val season: Int?, val episode: Int?) {
        val key: String get() = if (season != null && episode != null) "$imdbId:$season:$episode" else imdbId
    }

    fun parseTitle(type: String, videoId: String): Title? {
        val parts = videoId.split(':')
        val imdb = parts.firstOrNull()?.takeIf { Regex("^tt\\d{5,10}$").matches(it) } ?: return null
        if (parts.size >= 3) {
            val s = parts[1].toIntOrNull() ?: return null
            val e = parts[2].toIntOrNull() ?: return null
            if (s < 1 || e < 1) return null
            return Title(imdb, "series", s, e)
        }
        return if (type.equals("movie", true)) Title(imdb, "movie", null, null) else null
    }

    fun rangeSource(url: String, headers: Map<String, String>) = MatroskaTextTrackReader.RangeSource { start, length ->
        runCatching {
            val requestHeaders = headers.filterKeys { !it.equals("Range", true) && !it.equals("Accept-Encoding", true) } +
                mapOf("Range" to "bytes=$start-${start + length - 1}", "Accept-Encoding" to "identity")
            val response = httpRequestRaw(
                method = "GET",
                url = url,
                headers = requestHeaders,
                body = "",
                maxResponseBodyBytes = length + 1024,
            )
            when (response.status) {
                206 -> response.bodyBytes
                200 -> if (start == 0L) response.bodyBytes.copyOf(minOf(length, response.bodyBytes.size)) else null
                416 -> ByteArray(0)
                else -> null
            }
        }.getOrNull()
    }

    private suspend fun getJson(url: String) = runCatching {
        val r = httpRequestRaw(method = "GET", url = url, headers = emptyMap(), body = "")
        if (r.status !in 200..299) null else Json.parseToJsonElement(r.body).jsonObject
    }.getOrNull()

    private fun titleQuery(title: Title): String = buildString {
        append("?imdb=").append(title.imdbId).append("&kind=").append(title.kind)
        if (title.season != null) append("&season=").append(title.season).append("&episode=").append(title.episode)
    }

    /**
     * Asked as soon as playback starts, with `reserve=1`: the server then holds the waiting translation ~2.5 minutes for
     * the video's own track (exact sync to the playing file) instead of starting it from a library file (owner 2026-12-12).
     */
    suspend fun wanted(title: Title): Boolean? {
        val json = getJson(BASE + titleQuery(title) + "&reserve=1") ?: return null
        return json["wanted"]?.jsonPrimitive?.booleanOrNull ?: false
    }

    /** No track will come after all (not an MKV, no text track, timeout): the server stops holding the translation. */
    suspend fun release(title: Title) {
        getJson(BASE + titleQuery(title) + "&release=1")
    }

    /** Which subtitles track our Hebrew track comes from: free (existing only) or not, and the viewer's own-key token. */
    data class Mode(val free: Boolean, val token: String?) {
        /** May this viewer start a new translation? Free track only with a key of their own. */
        val maySend: Boolean get() = !free || token != null
    }

    private val TOKEN_IN_URL = Regex("/u/([A-Za-z0-9_-]{8,64})/")

    fun modeOf(subtitle: AddonSubtitle): Mode = Mode(
        free = subtitle.url.contains("/hebsubs/existing/"),
        token = TOKEN_IN_URL.find(subtitle.url)?.groupValues?.get(1),
    )

    suspend fun send(title: Title, lang: String, filename: String?, srt: String, mode: Mode): String? = runCatching {
        val body = buildJsonObject {
            if (mode.free) put("track", "free")
            mode.token?.let { put("token", it) }
            put("imdbId", title.imdbId)
            put("kind", title.kind)
            put("season", title.season?.let(::JsonPrimitive) ?: JsonNull)
            put("episode", title.episode?.let(::JsonPrimitive) ?: JsonNull)
            put("lang", lang)
            put("filename", filename?.let(::JsonPrimitive) ?: JsonNull)
            put("text", srt)
        }.toString()
        val r = httpRequestRaw(
            method = "POST",
            url = BASE,
            headers = mapOf("Content-Type" to "application/json"),
            body = body,
        )
        Json.parseToJsonElement(r.body).jsonObject["status"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /** The server's state of [title]'s Hebrew subtitle (ready, or a short line to show), null on a network error. */
    suspend fun status(title: Title): Status? {
        val json = getJson(BASE + "?key=" + title.key.replace(":", "%3A")) ?: return null
        return Status(
            ready = json["ready"]?.jsonPrimitive?.booleanOrNull == true,
            label = (json["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() },
        )
    }

    /** Our main Hebrew track of the Shonti subtitles addon (also through Shonti Data). */
    fun isShontiMainTrack(subtitle: AddonSubtitle): Boolean =
        subtitle.id.startsWith("shonti-heb-") &&
            !subtitle.id.startsWith("shonti-heb-search") &&
            subtitle.url.contains("/subs/")
}

/** Runs once the addon subtitles are in and our Hebrew track is among them. */
@Composable
internal fun PlayerScreenRuntime.BindShontiEmbeddedSubsEffect(addonSubtitles: List<AddonSubtitle>) {
    val mainTrack = addonSubtitles.firstOrNull(ShontiEmbeddedSubs::isShontiMainTrack)
    val hasShontiTrack = mainTrack != null
    val mode = mainTrack?.let(ShontiEmbeddedSubs::modeOf)
    LaunchedEffect(activeVideoId, activeSourceUrl, mode) {
        if (mode == null) return@LaunchedEffect
        translateEmbeddedSubtitlesIfNeeded(mode)
    }
    LaunchedEffect(activeVideoId, activeSourceUrl, hasShontiTrack) {
        if (!hasShontiTrack) return@LaunchedEffect
        watchShontiSubtitleStatus()
    }
}

/**
 * While our Hebrew track is on screen and not ready yet, asks the server every 20 seconds and shows a live line
 * ("הכתוביות בעברית בתרגום: 62%", "בתור לתרגום, מקום 3"), whatever made the subtitle (a found source, an upload, or
 * the track this app sent). When it is ready, the line goes away and the finished subtitle is loaded in place.
 */
private suspend fun PlayerScreenRuntime.watchShontiSubtitleStatus() {
    if (isLiveTvPlayback) return
    val type = activeAddonSubtitleType.takeIf { it.isNotBlank() } ?: return
    val title = ShontiEmbeddedSubs.parseTitle(type, activeVideoId ?: return) ?: return
    val streamUrl = activeSourceUrl
    var waitedMs = 0L
    var sawNotReady = false
    try {
        while (activeSourceUrl == streamUrl && waitedMs < ShontiEmbeddedSubs.STATUS_MAX_MS) {
            val selectedKey = selectedAddonSubtitleId
            val selected = SubtitleRepository.addonSubtitles.value.firstOrNull { it.selectionKey == selectedKey }
            val onShonti = selected != null && useCustomSubtitles && ShontiEmbeddedSubs.isShontiMainTrack(selected)
            if (onShonti || title.key in ShontiEmbeddedSubs.sent) {
                val status = ShontiEmbeddedSubs.status(title)
                if (status != null) {
                    if (status.ready) {
                        ShontiEmbeddedSubs.statusLine.value = null
                        if (sawNotReady) onShontiTranslationReady()
                        return
                    }
                    sawNotReady = true
                    ShontiEmbeddedSubs.statusLine.value = if (onShonti) status.label else null
                }
            } else {
                ShontiEmbeddedSubs.statusLine.value = null
            }
            delay(ShontiEmbeddedSubs.STATUS_EVERY_MS)
            waitedMs += ShontiEmbeddedSubs.STATUS_EVERY_MS
        }
    } finally {
        ShontiEmbeddedSubs.statusLine.value = null
    }
}

/** The live line, shown at the top of the video while our Hebrew subtitle is being prepared. */
@Composable
internal fun ShontiSubtitleStatusLine(modifier: Modifier = Modifier) {
    val status by ShontiEmbeddedSubs.statusLine.collectAsState()
    val preparing by ShontiEmbeddedSubs.preparingLine.collectAsState()
    val line = preparing ?: status
    val last = remember { arrayOf("") }
    line?.let { last[0] = it }
    AnimatedVisibility(visible = line != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Text(
            text = "💬 " + last[0],
            color = Color.White,
            fontSize = 13.sp,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

private suspend fun PlayerScreenRuntime.translateEmbeddedSubtitlesIfNeeded(mode: ShontiEmbeddedSubs.Mode) {
    if (isLiveTvPlayback || activeTorrentInfoHash != null) return
    // Free track without a Gemini key of their own: only what already exists, nothing is translated for them.
    if (!mode.maySend) return
    val streamUrl = activeSourceUrl
    if (!streamUrl.startsWith("http://", true) && !streamUrl.startsWith("https://", true)) return
    val type = activeAddonSubtitleType.takeIf { it.isNotBlank() } ?: return
    val title = ShontiEmbeddedSubs.parseTitle(type, activeVideoId ?: return) ?: return
    if (!ShontiEmbeddedSubs.attempted.add(title.key)) return
    val headers = activeSourceHeaders
    val filename = activeSubtitleExtras?.filename
    // Send the track only when the server has no source for the title; read it either way for instant mode.
    // Asked right away (before the start delay), so the server holds the waiting translation for this track.
    var wanted = false
    try {
        wanted = ShontiEmbeddedSubs.wanted(title) == true
        delay(ShontiEmbeddedSubs.START_DELAY_MS)
        // Nothing to do when the Hebrew is already in the library.
        val before = ShontiEmbeddedSubs.status(title)
        if (before == null) {
            ShontiEmbeddedSubs.attempted.remove(title.key) // try again on the next play
            if (wanted) ShontiEmbeddedSubs.release(title)
            return
        }
        if (before.ready) return
        val reader = MatroskaTextTrackReader(source = ShontiEmbeddedSubs.rangeSource(streamUrl, headers))
        val outcome = withTimeoutOrNull(ShontiEmbeddedSubs.READ_TIMEOUT_MS) { reader.read(EmbeddedTrackPicker::pick) }
        val result = (outcome as? MatroskaTextTrackReader.Outcome.Ok)?.result ?: run {
            if (wanted) ShontiEmbeddedSubs.release(title)
            return
        }
        val lang = EmbeddedTrackPicker.serverLanguage(result.track) ?: run {
            if (wanted) ShontiEmbeddedSubs.release(title)
            return
        }
        if (wanted) {
            val status = ShontiEmbeddedSubs.send(title, lang, filename, MatroskaTextTrackReader.toSrt(result.cues), mode)
            if (status == "queued") {
                ShontiEmbeddedSubs.sent.add(title.key)
                NuvioToastController.show(
                    heEn("אין עדיין כתוביות בעברית. מתרגמים עכשיו, ובינתיים מוצג תרגום מהיר.", "No Hebrew subtitles yet. Translating now; a quick translation shows meanwhile."),
                    durationMillis = 6_000L,
                )
            }
        }
        // Instant mode: Hebrew for the next lines within seconds, until the full translation is in.
        runQuickMode(title, lang, result.cues, streamUrl, mode)
    } catch (e: CancellationException) {
        // The stream changed or the player closed: try again next time.
        ShontiEmbeddedSubs.quickCues.value = emptyList()
        ShontiEmbeddedSubs.attempted.remove(title.key)
        // The hold must not keep the translation waiting once nobody reads the track.
        if (wanted) withContext(NonCancellable) { ShontiEmbeddedSubs.release(title) }
        throw e
    } catch (_: Exception) {
        ShontiEmbeddedSubs.quickCues.value = emptyList()
        if (wanted) ShontiEmbeddedSubs.release(title)
    }
}

/**
 * Instant mode: sends the track's lines in blocks of 40 (aligned on the track, so another viewer of the same file hits
 * the server's cache), starting with the block at the viewer's position and going up to 6 minutes ahead, and keeps
 * the Hebrew in [ShontiEmbeddedSubs.quickCues] for ShontiQuickSubtitleOverlay. Only while our Hebrew track is the one
 * chosen; stops when the full translation is in, the stream changes, or the server says no.
 */
private suspend fun PlayerScreenRuntime.runQuickMode(
    title: ShontiEmbeddedSubs.Title,
    lang: String,
    cues: List<MatroskaTextTrackReader.Cue>,
    streamUrl: String,
    mode: ShontiEmbeddedSubs.Mode,
) {
    val lines = cues.filter { it.text.isNotBlank() }
    val blocks = lines.chunked(ShontiEmbeddedSubs.QUICK_BLOCK)
    if (blocks.isEmpty()) return
    var first = true
    val done = BooleanArray(blocks.size)
    val shown = ArrayList<ShontiEmbeddedSubs.QuickCue>()
    var failures = 0
    ShontiEmbeddedSubs.quickCues.value = emptyList()
    while (activeSourceUrl == streamUrl && failures < 6) {
        val selectedKey = selectedAddonSubtitleId
        val selected = SubtitleRepository.addonSubtitles.value.firstOrNull { it.selectionKey == selectedKey }
        if (selected == null || !useCustomSubtitles || !ShontiEmbeddedSubs.isShontiMainTrack(selected)) {
            delay(3_000)
            continue
        }
        val pos = currentPlaybackPositionMs()
        // The block the viewer is in (the first one that has not ended yet), then the next ones within reach.
        val from = blocks.indexOfFirst { it.last().endMs >= pos }
        if (from < 0) break
        val next = (from until blocks.size).firstOrNull {
            !done[it] && blocks[it].first().startMs <= pos + ShontiEmbeddedSubs.QUICK_LOOKAHEAD_MS
        }
        if (next == null) {
            delay(3_000)
            continue
        }
        // The first request takes the next 3 blocks at once, and playback waits for it (up to 12 seconds; Play
        // starts without waiting). Later requests are one block each, well ahead of the viewer.
        val take = if (first) (next until minOf(blocks.size, next + ShontiEmbeddedSubs.QUICK_FIRST_BLOCKS)).filter { !done[it] } else listOf(next)
        val block = take.flatMap { blocks[it] }
        val startIndex = next * ShontiEmbeddedSubs.QUICK_BLOCK
        val before = lines.subList(maxOf(0, startIndex - ShontiEmbeddedSubs.QUICK_BEFORE), startIndex).map { it.text }
        val waiting = first && playbackSnapshot.isPlaying
        first = false
        if (waiting) {
            playerController?.pause()
            ShontiEmbeddedSubs.preparingLine.value = heEn("מכינים כתוביות בעברית, כמה שניות... (▶ להתחיל בלי לחכות)", "Preparing Hebrew subtitles, a few seconds... (▶ start without waiting)")
        }
        val answer = try {
            if (waiting) {
                withTimeoutOrNull(ShontiEmbeddedSubs.QUICK_WAIT_MS) { ShontiEmbeddedSubs.quick(title, lang, block.map { it.text }, before, mode) }
            } else {
                ShontiEmbeddedSubs.quick(title, lang, block.map { it.text }, before, mode)
            }
        } finally {
            if (waiting) {
                ShontiEmbeddedSubs.preparingLine.value = null
                // Play again unless the viewer already did, or left (a cancelled wait = the player is closing).
                if (coroutineContext.isActive && activeSourceUrl == streamUrl && !playbackSnapshot.isPlaying) playerController?.play()
            }
        }
        when (answer) {
            is ShontiEmbeddedSubs.Quick.Lines -> {
                take.forEach { done[it] = true }
                failures = 0
                block.forEachIndexed { i, c ->
                    val text = ShontiEmbeddedSubs.plain(answer.lines.getOrNull(i).orEmpty())
                    if (text.isNotEmpty()) shown.add(ShontiEmbeddedSubs.QuickCue(c.startMs, c.endMs, text))
                }
                shown.sortBy { it.startMs }
                ShontiEmbeddedSubs.quickCues.value = shown.toList()
            }
            ShontiEmbeddedSubs.Quick.Ready -> return // watchShontiSubtitleStatus loads the full translation
            ShontiEmbeddedSubs.Quick.Stop -> break
            null -> {
                failures++
                delay(5_000)
            }
        }
    }
    ShontiEmbeddedSubs.quickCues.value = emptyList()
}

private fun PlayerScreenRuntime.onShontiTranslationReady() {
    ShontiEmbeddedSubs.quickCues.value = emptyList()
    val selectedKey = selectedAddonSubtitleId
    val selected = SubtitleRepository.addonSubtitles.value.firstOrNull { it.selectionKey == selectedKey }
    if (selected != null && useCustomSubtitles && ShontiEmbeddedSubs.isShontiMainTrack(selected)) {
        // A new URL, so the player loads the finished file instead of the "being prepared" line.
        val freshUrl = selected.url + (if ('?' in selected.url) "&" else "?") + "ready=1"
        SubtitleRepository.replaceSubtitleUrl(selected.url, freshUrl)
        selectedAddonSubtitleId = freshUrl
        attachSelectedAddonSubtitleWithAutoSync(freshUrl)
        NuvioToastController.show(heEn("הכתוביות בעברית מוכנות ומוצגות עכשיו.", "Hebrew subtitles are ready and showing now."), durationMillis = 5_000L)
    } else {
        NuvioToastController.show(heEn("הכתוביות בעברית מוכנות. אפשר לבחור אותן ברשימת הכתוביות.", "Hebrew subtitles are ready. Pick them in the subtitles list."), durationMillis = 5_000L)
    }
}

/**
 * Instant mode: draws the Hebrew line of the moment from ShontiEmbeddedSubs.quickCues (translated a few seconds
 * earlier, see runQuickMode) while the full translation is still being made, only while our Hebrew track is chosen.
 */
@Composable
internal fun PlayerScreenRuntime.ShontiQuickSubtitleOverlay(modifier: Modifier = Modifier) {
    val cues by ShontiEmbeddedSubs.quickCues.collectAsState()
    val selectedKey = selectedAddonSubtitleId
    val onShonti = useCustomSubtitles && SubtitleRepository.addonSubtitles.value
        .firstOrNull { it.selectionKey == selectedKey }
        ?.let(ShontiEmbeddedSubs::isShontiMainTrack) == true
    if (!onShonti || cues.isEmpty()) return
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(cues) {
        while (true) {
            text = quickCueAt(cues, currentPlaybackPositionMs())?.text
            delay(120)
        }
    }
    val line = text ?: return
    Text(
        text = line,
        color = Color.White,
        fontSize = 18.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        style = androidx.compose.ui.text.TextStyle(
            textDirection = androidx.compose.ui.text.style.TextDirection.Rtl,
            shadow = androidx.compose.ui.graphics.Shadow(
                color = Color.Black,
                offset = androidx.compose.ui.geometry.Offset(2f, 2f),
                blurRadius = 6f,
            ),
        ),
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** The cue showing at [pos] (cues sorted by start), or null between lines. */
internal fun quickCueAt(cues: List<ShontiEmbeddedSubs.QuickCue>, pos: Long): ShontiEmbeddedSubs.QuickCue? {
    var lo = 0
    var hi = cues.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (cues[mid].startMs <= pos) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    if (found < 0) return null
    // Overlapping lines: the latest one that started and has not ended.
    for (i in found downTo maxOf(0, found - 3)) if (cues[i].endMs >= pos) return cues[i]
    return null
}
