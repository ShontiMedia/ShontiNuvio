package com.nuvio.tv.ui.screens.player

import android.util.Log
import android.widget.Toast
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.shonti.embeddedsubs.EmbeddedTrackPicker
import com.nuvio.tv.shonti.embeddedsubs.MatroskaTextTrackReader
import com.nuvio.tv.ui.screens.player.autosync.bubble.AutoSyncBubbleKind
import com.nuvio.tv.ui.screens.player.autosync.bubble.showAutoSyncMessage
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.zip.Inflater
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: when a title has no Hebrew subtitle yet, the English (or other) subtitle track inside the video file is
 * read (MatroskaTextTrackReader: small range reads, never the video) and sent to shonti-nuvio.dev, where our usual
 * engine translates it to Hebrew (same queue as an upload on /subs: AI label, no translation for Hebrew originals).
 * When the translation is ready, the Shonti Hebrew track that is on screen is loaded again.
 *
 * Only for direct HTTP streams (debrid and the like): a torrent would have to download most of the file for it.
 * The server says first whether the title needs it at all, so a title that has Hebrew costs one small request.
 *
 * Free track (our track's URL goes through /hebsubs/existing/): nothing new is translated unless the viewer linked their
 * own Gemini key (/existing/u/<token>/); then the track and the instant mode run on that key only (owner 2026-12-04).
 */
internal object ShontiEmbeddedSubs {
    const val TAG = "ShontiEmbeddedSubs"
    private const val RANGE_ATTEMPTS = 5
    private const val RANGE_RETRY_MS = 1_000L
    private const val RANGE_RETRY_MAX_MS = 15_000L
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/embedded"
    /** Lets the stream start first: reading the index competes with the video for bandwidth. */
    const val START_DELAY_MS = 10_000L
    const val READ_TIMEOUT_MS = 5 * 60_000L
    /** How often the live status line asks the server while a Hebrew subtitle is being prepared. */
    const val STATUS_EVERY_MS = 20_000L
    /** The status line stops asking after this long (a stuck job should not poll for the whole film). */
    const val STATUS_MAX_MS = 60 * 60_000L

    /** Titles tried in this app run (one try per title: the server keeps the result for everyone). */
    val attempted: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Titles whose embedded track this app sent, so the "ready" notice is shown even when another track is on. */
    val sent: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** The live line on screen while our Hebrew subtitle is being prepared ("בתרגום: 62%"), null when hidden. */
    val statusLine = MutableStateFlow<String?>(null)

    /** The title + stream the status watcher runs for, so it is started once. */
    @Volatile var watching: String? = null

    data class Status(val ready: Boolean, val label: String?)

    /** One instant-mode line on screen. */
    data class QuickCue(val startMs: Long, val endMs: Long, val text: String)

    /** Instant-mode Hebrew lines so far, sorted by time; empty when instant mode is off. */
    val quickCues = MutableStateFlow<List<QuickCue>>(emptyList())

    /** The player's position (main thread), set by the controller that runs instant mode. */
    @Volatile var positionMs: (() -> Long?)? = null

    /** Lines per instant-mode request: one translation batch on the server, about 5 seconds. */
    const val QUICK_BLOCK = 40
    /** The first request takes this many blocks at once (120 lines, three batches in parallel, 10-15 seconds). */
    const val QUICK_FIRST_BLOCKS = 3
    /** Source lines before a request, sent as context (the full run shows the same number to each batch). */
    const val QUICK_BEFORE = 5
    /** Playback waits at most this long for the first Hebrew lines (owner 2026-12-04: pause with a way to skip; 25 s cut to 12 s). */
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

    private const val QUICK_URL = "https://shonti-nuvio.dev/api/public/hebsubs/quick"

    private val quickHttp: OkHttpClient by lazy {
        http.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS).build()
    }

    /** Asks for the Hebrew of [lines] right away. Null on a network error (try again). */
    suspend fun quick(title: Title, lang: String, lines: List<String>, before: List<String>, mode: Mode): Quick? = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("key", title.key)
                .put("lang", lang)
                .put("lines", org.json.JSONArray(lines))
                .put("before", org.json.JSONArray(before))
                .apply { mode.token?.let { put("token", it) } }
                .toString()
                .toRequestBody("application/json".toMediaType())
            // Cancellable: the player's wait (withTimeoutOrNull) cancels the call itself. A plain execute() kept
            // blocking until the server answered, so playback could stay paused well past the wait.
            val call = quickHttp.newCall(Request.Builder().url(QUICK_URL).post(body).build())
            val response = kotlinx.coroutines.suspendCancellableCoroutine<okhttp3.Response> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                        if (cont.isActive) cont.resumeWith(Result.failure(e))
                    }
                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
                    }
                })
            }
            response.use { r ->
                if (r.code == 429) return@runCatching Quick.Stop
                if (!r.isSuccessful) return@runCatching null
                val json = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                when (json.optString("status")) {
                    "ok" -> {
                        val arr = json.optJSONArray("lines") ?: return@runCatching null
                        Quick.Lines(List(arr.length()) { arr.optString(it) })
                    }
                    "ready" -> Quick.Ready
                    else -> Quick.Stop
                }
            }
        }.getOrNull()
    }

    /** Subtitle markup the reader may leave in (ASS overrides, HTML tags) is not shown. */
    fun plain(text: String): String = text
        .replace(Regex("\\{[^}]*\\}"), "")
        .replace(Regex("<[^>]+>"), "")
        .replace("\\N", "\n").replace("\\n", "\n")
        .trim()


    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** Which subtitles track our Hebrew track comes from: free (existing only) or not, and the viewer's own-key token. */
    data class Mode(val free: Boolean, val token: String?) {
        /** May this viewer start a new translation? Free track only with a key of their own. */
        val maySend: Boolean get() = !free || token != null
    }

    private val TOKEN_IN_URL = Regex("/u/([A-Za-z0-9_-]{8,64})/")

    fun modeOf(subtitle: Subtitle): Mode = Mode(
        free = subtitle.url.contains("/hebsubs/existing/"),
        token = TOKEN_IN_URL.find(subtitle.url)?.groupValues?.get(1),
    )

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

    fun rangeSource(url: String, headers: Map<String, String>): MatroskaTextTrackReader.RangeSource {
        // Hundreds of small reads next to the player's own: hosts refuse some of them (too many requests) or drop
        // the connection. A refused read is tried again, and every read of this file waits out the same pause.
        val pauseUntil = java.util.concurrent.atomic.AtomicLong(0L)
        val failures = java.util.concurrent.atomic.AtomicInteger(0)
        return MatroskaTextTrackReader.RangeSource { start, length ->
            withContext(Dispatchers.IO) {
                var result: ByteArray? = null
                for (attempt in 0 until RANGE_ATTEMPTS) {
                    (pauseUntil.get() - android.os.SystemClock.elapsedRealtime()).takeIf { it > 0 }?.let { delay(it) }
                    var retry = false
                    var problem: String? = null
                    var retryAfterMs: Long? = null
                    try {
                        val request = Request.Builder().url(url).apply {
                            headers.forEach { (k, v) -> if (!k.equals("Range", true)) header(k, v) }
                            header("Range", "bytes=$start-${start + length - 1}")
                        }.build()
                        http.newCall(request).execute().use { response ->
                            when (val code = response.code) {
                                206 -> result = response.body?.bytes()
                                // A server without ranges: only the very start of the file is usable.
                                200 -> if (start == 0L) result = response.body?.byteStream()?.use { s -> readUpTo(s, length) }
                                416 -> result = ByteArray(0)
                                else -> {
                                    problem = "HTTP $code"
                                    retry = code == 408 || code == 429 || code >= 500
                                    retryAfterMs = response.header("Retry-After")?.trim()?.toLongOrNull()?.times(1_000)
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problem = e.javaClass.simpleName
                        retry = e is java.io.IOException
                    }
                    // The reason only, never the address (it can hold a key). A few lines are enough.
                    problem?.let { if (failures.incrementAndGet() <= 5) Log.i(TAG, "range read: $it (attempt ${attempt + 1})") }
                    if (result != null || !retry) break
                    val pause = (retryAfterMs ?: (RANGE_RETRY_MS shl attempt)).coerceIn(RANGE_RETRY_MS, RANGE_RETRY_MAX_MS)
                    val until = android.os.SystemClock.elapsedRealtime() + pause
                    pauseUntil.updateAndGet { maxOf(it, until) }
                }
                result
            }
        }
    }

    private fun readUpTo(stream: java.io.InputStream, length: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(length, 1 shl 20))
        val buf = ByteArray(16 * 1024)
        while (out.size() < length) {
            val n = stream.read(buf, 0, minOf(buf.size, length - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun inflate(data: ByteArray): ByteArray? = runCatching {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 3)
            val buf = ByteArray(8 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }.getOrNull()

    private fun titleQuery(title: Title): String = buildString {
        append("?imdb=").append(title.imdbId).append("&kind=").append(title.kind)
        if (title.season != null) append("&season=").append(title.season).append("&episode=").append(title.episode)
    }

    /**
     * Does the server want this title's track? Null when it could not be asked. Asked as soon as playback starts with
     * `reserve=1`: the server then holds the waiting translation ~2.5 minutes for this track, which matches the playing
     * file exactly, instead of starting it from a library file (owner 2026-12-12: embedded first).
     */
    suspend fun wanted(title: Title): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(BASE + titleQuery(title) + "&reserve=1").build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                JSONObject(r.body?.string().orEmpty()).optBoolean("wanted", false)
            }
        }.getOrNull()
    }

    /** No track will come after all (not an MKV, no text track, timeout): the server stops holding the translation. */
    suspend fun release(title: Title) {
        withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(Request.Builder().url(BASE + titleQuery(title) + "&release=1").build()).execute().close()
            }
        }
    }

    /** Sends the track. Returns the server's status ("queued", "exists", "rejected"…), or null on a network error. */
    suspend fun send(title: Title, lang: String, filename: String?, srt: String, mode: Mode): String? = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("imdbId", title.imdbId)
                .put("kind", title.kind)
                .put("season", title.season ?: JSONObject.NULL)
                .put("episode", title.episode ?: JSONObject.NULL)
                .put("lang", lang)
                .put("filename", filename ?: JSONObject.NULL)
                .put("text", srt)
                .apply {
                    if (mode.free) put("track", "free")
                    mode.token?.let { put("token", it) }
                }
                .toString()
                .toRequestBody("application/json".toMediaType())
            http.newCall(Request.Builder().url(BASE).post(body).build()).execute().use { r ->
                val json = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                val status = json.optString("status")
                if (status == "rejected") Log.i(TAG, "server rejected the track: ${json.optString("reason")}")
                status.ifBlank { null }
            }
        }.getOrNull()
    }

    /** The server's state of [title]'s Hebrew subtitle (ready, or a short line to show), null on a network error. */
    suspend fun status(title: Title): Status? = withContext(Dispatchers.IO) {
        runCatching {
            val url = BASE + "?key=" + URLEncoder.encode(title.key, "UTF-8")
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val json = JSONObject(r.body?.string().orEmpty())
                Status(
                    ready = json.optBoolean("ready", false),
                    label = json.optString("label").takeIf { it.isNotBlank() && it != "null" },
                )
            }
        }.getOrNull()
    }

    /** Our main Hebrew track of the Shonti subtitles addon (also through Shonti Data). */
    fun isShontiMainTrack(subtitle: Subtitle): Boolean =
        subtitle.id.startsWith("shonti-heb-") &&
            !subtitle.id.startsWith("shonti-heb-search") &&
            subtitle.url.contains("/subs/")
}

/**
 * Called once the addon subtitles are in. Starts the embedded-track translation in the background when the list has
 * our Hebrew track (so the user will see the result) and the stream is a direct HTTP file.
 */
internal fun PlayerRuntimeController.maybeTranslateEmbeddedSubtitles(subtitles: List<Subtitle>) {
    val mainTrack = subtitles.firstOrNull(ShontiEmbeddedSubs::isShontiMainTrack) ?: return
    val request = buildSubtitleFetchRequest() ?: return
    val title = ShontiEmbeddedSubs.parseTitle(request.type, request.videoId ?: request.id) ?: return
    val streamUrl = currentStreamUrl
    watchShontiSubtitleStatus(title, streamUrl)
    // Free track without a Gemini key of their own: only what already exists, nothing is translated for them.
    val mode = ShontiEmbeddedSubs.modeOf(mainTrack)
    if (!mode.maySend) return
    if (!streamUrl.startsWith("http://", true) && !streamUrl.startsWith("https://", true)) return
    if (isTorrentStream || isServerStream) return
    if (com.nuvio.tv.reshaped.livetv.LiveTvPlaybackRegistry.isLiveTv(streamUrl)) return
    if (!ShontiEmbeddedSubs.attempted.add(title.key)) return
    val headers = currentHeaders
    val filename = currentFilename

    scope.launch {
        // Send the track only when the server has no source for the title; read it either way for instant mode.
        // Asked right away (before the start delay), so the server holds the waiting translation for this track.
        var wanted = false
        try {
            wanted = ShontiEmbeddedSubs.wanted(title) == true
            delay(ShontiEmbeddedSubs.START_DELAY_MS)
            if (currentStreamUrl != streamUrl) {
                ShontiEmbeddedSubs.attempted.remove(title.key)
                if (wanted) ShontiEmbeddedSubs.release(title)
                return@launch
            }
            // Nothing to do when the Hebrew is already in the library.
            val before = ShontiEmbeddedSubs.status(title)
            if (before == null) {
                ShontiEmbeddedSubs.attempted.remove(title.key) // try again on the next play
                if (wanted) ShontiEmbeddedSubs.release(title)
                return@launch
            }
            if (before.ready) {
                // Nothing was tried. A subtitle can be withdrawn later (it was another episode's): then the next play sends the track.
                ShontiEmbeddedSubs.attempted.remove(title.key)
                return@launch
            }

            val reader = MatroskaTextTrackReader(
                source = ShontiEmbeddedSubs.rangeSource(streamUrl, headers),
                inflate = ShontiEmbeddedSubs::inflate,
                log = { Log.d(ShontiEmbeddedSubs.TAG, it) },
            )
            val outcome = withTimeoutOrNull(ShontiEmbeddedSubs.READ_TIMEOUT_MS) {
                withContext(Dispatchers.IO) { reader.read(EmbeddedTrackPicker::pick) }
            }
            val result = when (outcome) {
                is MatroskaTextTrackReader.Outcome.Ok -> outcome.result
                is MatroskaTextTrackReader.Outcome.Skipped -> {
                    Log.i(ShontiEmbeddedSubs.TAG, "${title.key}: no track read (${outcome.reason})")
                    if (wanted) ShontiEmbeddedSubs.release(title)
                    // A network failure, not a file without a usable track: try again on the next play.
                    if (outcome.reason.endsWith("read-failed")) ShontiEmbeddedSubs.attempted.remove(title.key)
                    return@launch
                }
                null -> {
                    Log.i(ShontiEmbeddedSubs.TAG, "${title.key}: reading the track timed out")
                    if (wanted) ShontiEmbeddedSubs.release(title)
                    return@launch
                }
            }
            val lang = EmbeddedTrackPicker.serverLanguage(result.track) ?: run {
                if (wanted) ShontiEmbeddedSubs.release(title)
                return@launch
            }
            if (wanted) {
                val srt = MatroskaTextTrackReader.toSrt(result.cues)
                val status = ShontiEmbeddedSubs.send(title, lang, filename, srt, mode)
                Log.i(
                    ShontiEmbeddedSubs.TAG,
                    "${title.key}: sent ${result.cues.size} lines ($lang, track ${result.track.number}, " +
                        "${result.requests} reads, ${result.bytes / 1024} KB) -> $status",
                )
                if (status == "queued") {
                    ShontiEmbeddedSubs.sent.add(title.key)
                    showAutoSyncMessage(
                        context,
                        AutoSyncBubbleKind.Working,
                        heEn("אין עדיין כתוביות בעברית. מתרגמים עכשיו, ובינתיים מוצג תרגום מהיר.", "No Hebrew subtitles yet. Translating now; a quick translation shows meanwhile."),
                        Toast.LENGTH_LONG,
                    )
                }
            }
            // Instant mode: Hebrew for the next lines within seconds, until the full translation is in.
            runQuickMode(title, lang, result.cues, streamUrl, mode)
            // The status watcher shows the progress and loads the result when it is ready.
        } catch (e: CancellationException) {
            // The viewer left before it was finished: the next play starts it again.
            ShontiEmbeddedSubs.attempted.remove(title.key)
            // The player closed: the hold must not keep the translation waiting.
            if (wanted) withContext(kotlinx.coroutines.NonCancellable) { ShontiEmbeddedSubs.release(title) }
            throw e
        } catch (e: Exception) {
            Log.w(ShontiEmbeddedSubs.TAG, "${title.key}: failed", e)
            if (wanted) ShontiEmbeddedSubs.release(title)
        }
    }
}

/**
 * While our Hebrew track is on screen and not ready yet, asks the server every 20 seconds and shows a live line
 * ("הכתוביות בעברית בתרגום: 62%", "בתור לתרגום, מקום 3"), whatever made the subtitle (a found source, an upload, or
 * the track this app sent). When it is ready, the line goes away and the finished subtitle is loaded in place.
 */
private fun PlayerRuntimeController.watchShontiSubtitleStatus(title: ShontiEmbeddedSubs.Title, streamUrl: String) {
    val watchKey = title.key + "|" + streamUrl
    if (ShontiEmbeddedSubs.watching == watchKey) return
    ShontiEmbeddedSubs.watching = watchKey
    ShontiEmbeddedSubs.statusLine.value = null
    scope.launch {
        val started = System.currentTimeMillis()
        var sawNotReady = false
        try {
            while (currentStreamUrl == streamUrl && System.currentTimeMillis() - started < ShontiEmbeddedSubs.STATUS_MAX_MS) {
                val selected = _uiState.value.selectedAddonSubtitle
                val onShonti = selected != null && ShontiEmbeddedSubs.isShontiMainTrack(selected)
                if (onShonti || title.key in ShontiEmbeddedSubs.sent) {
                    val status = ShontiEmbeddedSubs.status(title)
                    if (status != null) {
                        if (status.ready) {
                            ShontiEmbeddedSubs.statusLine.value = null
                            if (sawNotReady) onShontiTranslationReady()
                            break
                        }
                        sawNotReady = true
                        ShontiEmbeddedSubs.statusLine.value = if (onShonti) status.label else null
                    }
                } else {
                    ShontiEmbeddedSubs.statusLine.value = null
                }
                delay(ShontiEmbeddedSubs.STATUS_EVERY_MS)
            }
        } finally {
            if (ShontiEmbeddedSubs.watching == watchKey) {
                ShontiEmbeddedSubs.watching = null
                ShontiEmbeddedSubs.statusLine.value = null
            }
        }
    }
}

/**
 * Instant mode: sends the track's lines in blocks of 40 (aligned on the track, so another viewer of the same file hits
 * the server's cache), starting with the block at the viewer's position and going up to 6 minutes ahead, and keeps
 * the Hebrew in [ShontiEmbeddedSubs.quickCues] for ShontiQuickSubtitleOverlay. Only while our Hebrew track is the one
 * chosen; stops when the full translation is in, the stream changes, or the server says no.
 */
private suspend fun PlayerRuntimeController.runQuickMode(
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
    ShontiEmbeddedSubs.positionMs = { currentPlaybackPositionMs() }
    ShontiEmbeddedSubs.quickCues.value = emptyList()
    try {
        while (currentStreamUrl == streamUrl && failures < 6) {
            val selected = _uiState.value.selectedAddonSubtitle
            if (selected == null || !ShontiEmbeddedSubs.isShontiMainTrack(selected)) {
                delay(3_000)
                continue
            }
            val pos = currentPlaybackPositionMs() ?: 0L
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
            val waiting = first && isPlaybackCurrentlyPlaying()
            first = false
            if (waiting) {
                setPlaybackPaused(true)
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
                    if (coroutineContext.isActive && currentStreamUrl == streamUrl && !isPlaybackCurrentlyPlaying()) setPlaybackPaused(false)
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
                ShontiEmbeddedSubs.Quick.Ready -> return // the status watcher loads the full translation
                ShontiEmbeddedSubs.Quick.Stop -> break
                null -> {
                    failures++
                    delay(5_000)
                }
            }
        }
        ShontiEmbeddedSubs.quickCues.value = emptyList()
    } catch (e: CancellationException) {
        ShontiEmbeddedSubs.quickCues.value = emptyList()
        throw e
    } finally {
        // The global must not keep this controller (player, context) alive after the viewer leaves.
        ShontiEmbeddedSubs.positionMs = null
    }
}

/** The translation is in: tell the user, and load our Hebrew track again when it is the one on screen. */
private fun PlayerRuntimeController.onShontiTranslationReady() {
    ShontiEmbeddedSubs.quickCues.value = emptyList()
    val selected = _uiState.value.selectedAddonSubtitle
    if (selected != null && ShontiEmbeddedSubs.isShontiMainTrack(selected)) {
        // A new URL, so neither the player nor its subtitle cache serves the "being prepared" line again.
        val fresh = selected.copy(
            url = selected.url + (if (selected.url.contains('?')) "&" else "?") + "ready=" + System.currentTimeMillis(),
        )
        _uiState.update { state ->
            state.copy(addonSubtitles = state.addonSubtitles.map { if (it.id == selected.id) fresh else it })
        }
        selectAddonSubtitle(fresh)
        _uiState.update { it.copy(selectedAddonSubtitle = fresh, selectedSubtitleTrackIndex = -1) }
        showAutoSyncMessage(context, AutoSyncBubbleKind.Success, heEn("הכתוביות בעברית מוכנות ומוצגות עכשיו.", "Hebrew subtitles are ready and showing now."), Toast.LENGTH_LONG)
    } else {
        showAutoSyncMessage(
            context,
            AutoSyncBubbleKind.Success,
            heEn("הכתוביות בעברית מוכנות. אפשר לבחור אותן ברשימת הכתוביות.", "Hebrew subtitles are ready. Pick them in the subtitles list."),
            Toast.LENGTH_LONG,
        )
    }
}
