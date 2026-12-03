package com.nuvio.tv.ui.screens.player

import android.util.Log
import android.widget.Toast
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.shonti.embeddedsubs.EmbeddedTrackPicker
import com.nuvio.tv.shonti.embeddedsubs.MatroskaTextTrackReader
import com.nuvio.tv.ui.screens.player.autosync.bubble.AutoSyncBubbleKind
import com.nuvio.tv.ui.screens.player.autosync.bubble.showAutoSyncMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

/**
 * ShontiNuvio: when a title has no Hebrew subtitle yet, the English (or other) subtitle track inside the video file is
 * read (MatroskaTextTrackReader: small range reads, never the video) and sent to shonti-nuvio.dev, where our usual
 * engine translates it to Hebrew (same queue as an upload on /subs: AI label, no translation for Hebrew originals).
 * When the translation is ready, the Shonti Hebrew track that is on screen is loaded again.
 *
 * Only for direct HTTP streams (debrid and the like): a torrent would have to download most of the file for it.
 * The server says first whether the title needs it at all, so a title that has Hebrew costs one small request.
 */
internal object ShontiEmbeddedSubs {
    const val TAG = "ShontiEmbeddedSubs"
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/embedded"
    /** Lets the stream start first: reading the index competes with the video for bandwidth. */
    const val START_DELAY_MS = 25_000L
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

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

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
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (k, v) -> if (!k.equals("Range", true)) header(k, v) }
                    header("Range", "bytes=$start-${start + length - 1}")
                }.build()
                http.newCall(request).execute().use { response ->
                    when (response.code) {
                        206 -> response.body?.bytes()
                        // A server without ranges: only the very start of the file is usable.
                        200 -> if (start == 0L) response.body?.byteStream()?.use { s -> readUpTo(s, length) } else null
                        416 -> ByteArray(0)
                        else -> null
                    }
                }
            }.getOrNull()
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

    /** Does the server want this title's track? Null when it could not be asked. */
    suspend fun wanted(title: Title): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            val q = buildString {
                append("?imdb=").append(title.imdbId).append("&kind=").append(title.kind)
                if (title.season != null) append("&season=").append(title.season).append("&episode=").append(title.episode)
            }
            http.newCall(Request.Builder().url(BASE + q).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                JSONObject(r.body?.string().orEmpty()).optBoolean("wanted", false)
            }
        }.getOrNull()
    }

    /** Sends the track. Returns the server's status ("queued", "exists", "rejected"…), or null on a network error. */
    suspend fun send(title: Title, lang: String, filename: String?, srt: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("imdbId", title.imdbId)
                .put("kind", title.kind)
                .put("season", title.season ?: JSONObject.NULL)
                .put("episode", title.episode ?: JSONObject.NULL)
                .put("lang", lang)
                .put("filename", filename ?: JSONObject.NULL)
                .put("text", srt)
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
    if (subtitles.none(ShontiEmbeddedSubs::isShontiMainTrack)) return
    val request = buildSubtitleFetchRequest() ?: return
    val title = ShontiEmbeddedSubs.parseTitle(request.type, request.videoId ?: request.id) ?: return
    val streamUrl = currentStreamUrl
    watchShontiSubtitleStatus(title, streamUrl)
    if (!streamUrl.startsWith("http://", true) && !streamUrl.startsWith("https://", true)) return
    if (isTorrentStream || isServerStream) return
    if (com.nuvio.tv.reshaped.livetv.LiveTvPlaybackRegistry.isLiveTv(streamUrl)) return
    if (!ShontiEmbeddedSubs.attempted.add(title.key)) return
    val headers = currentHeaders
    val filename = currentFilename

    scope.launch {
        try {
            delay(ShontiEmbeddedSubs.START_DELAY_MS)
            if (currentStreamUrl != streamUrl) {
                ShontiEmbeddedSubs.attempted.remove(title.key)
                return@launch
            }
            val wanted = ShontiEmbeddedSubs.wanted(title)
            if (wanted == null) {
                ShontiEmbeddedSubs.attempted.remove(title.key) // try again on the next play
                return@launch
            }
            if (!wanted) return@launch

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
                    Log.i(ShontiEmbeddedSubs.TAG, "${title.key}: no track sent (${outcome.reason})")
                    return@launch
                }
                null -> {
                    Log.i(ShontiEmbeddedSubs.TAG, "${title.key}: reading the track timed out")
                    return@launch
                }
            }
            val lang = EmbeddedTrackPicker.serverLanguage(result.track) ?: return@launch
            val srt = MatroskaTextTrackReader.toSrt(result.cues)
            val status = ShontiEmbeddedSubs.send(title, lang, filename, srt)
            Log.i(
                ShontiEmbeddedSubs.TAG,
                "${title.key}: sent ${result.cues.size} lines ($lang, track ${result.track.number}, " +
                    "${result.requests} reads, ${result.bytes / 1024} KB) -> $status",
            )
            if (status != "queued") return@launch

            ShontiEmbeddedSubs.sent.add(title.key)
            showAutoSyncMessage(
                context,
                AutoSyncBubbleKind.Working,
                "אין עדיין כתוביות בעברית. מתרגמים עכשיו את הכתוביות שבתוך הקובץ, זה לוקח כמה דקות.",
                Toast.LENGTH_LONG,
            )
            // The status watcher shows the progress and loads the result when it is ready.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(ShontiEmbeddedSubs.TAG, "${title.key}: failed", e)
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

/** The translation is in: tell the user, and load our Hebrew track again when it is the one on screen. */
private fun PlayerRuntimeController.onShontiTranslationReady() {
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
        showAutoSyncMessage(context, AutoSyncBubbleKind.Success, "הכתוביות בעברית מוכנות ומוצגות עכשיו.", Toast.LENGTH_LONG)
    } else {
        showAutoSyncMessage(
            context,
            AutoSyncBubbleKind.Success,
            "הכתוביות בעברית מוכנות. אפשר לבחור אותן ברשימת הכתוביות.",
            Toast.LENGTH_LONG,
        )
    }
}
