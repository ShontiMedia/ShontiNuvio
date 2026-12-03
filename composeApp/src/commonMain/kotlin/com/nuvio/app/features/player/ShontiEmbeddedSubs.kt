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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.player.embeddedsubs.EmbeddedTrackPicker
import com.nuvio.app.features.player.embeddedsubs.MatroskaTextTrackReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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

/**
 * ShontiNuvio (same as the TV app's ShontiEmbeddedSubsTranslation): when a title has no Hebrew subtitle yet, the
 * English (or other) subtitle track inside the video file is read with small range reads (MatroskaTextTrackReader,
 * never the video itself) and sent to shonti-nuvio.dev, where our usual engine translates it to Hebrew. When it is
 * ready, the Shonti Hebrew track on screen is loaded again. Direct HTTP files only (not torrents, not live TV).
 */
internal object ShontiEmbeddedSubs {
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/embedded"
    const val START_DELAY_MS = 25_000L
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

    suspend fun wanted(title: Title): Boolean? {
        val q = buildString {
            append("?imdb=").append(title.imdbId).append("&kind=").append(title.kind)
            if (title.season != null) append("&season=").append(title.season).append("&episode=").append(title.episode)
        }
        val json = getJson(BASE + q) ?: return null
        return json["wanted"]?.jsonPrimitive?.booleanOrNull ?: false
    }

    suspend fun send(title: Title, lang: String, filename: String?, srt: String): String? = runCatching {
        val body = buildJsonObject {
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
    val hasShontiTrack = addonSubtitles.any(ShontiEmbeddedSubs::isShontiMainTrack)
    LaunchedEffect(activeVideoId, activeSourceUrl, hasShontiTrack) {
        if (!hasShontiTrack) return@LaunchedEffect
        translateEmbeddedSubtitlesIfNeeded()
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
    val line by ShontiEmbeddedSubs.statusLine.collectAsState()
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

private suspend fun PlayerScreenRuntime.translateEmbeddedSubtitlesIfNeeded() {
    if (isLiveTvPlayback || activeTorrentInfoHash != null) return
    val streamUrl = activeSourceUrl
    if (!streamUrl.startsWith("http://", true) && !streamUrl.startsWith("https://", true)) return
    val type = activeAddonSubtitleType.takeIf { it.isNotBlank() } ?: return
    val title = ShontiEmbeddedSubs.parseTitle(type, activeVideoId ?: return) ?: return
    if (!ShontiEmbeddedSubs.attempted.add(title.key)) return
    val headers = activeSourceHeaders
    val filename = activeSubtitleExtras?.filename
    try {
        delay(ShontiEmbeddedSubs.START_DELAY_MS)
        val wanted = ShontiEmbeddedSubs.wanted(title)
        if (wanted == null) {
            ShontiEmbeddedSubs.attempted.remove(title.key) // try again on the next play
            return
        }
        if (!wanted) return
        val reader = MatroskaTextTrackReader(source = ShontiEmbeddedSubs.rangeSource(streamUrl, headers))
        val outcome = withTimeoutOrNull(ShontiEmbeddedSubs.READ_TIMEOUT_MS) { reader.read(EmbeddedTrackPicker::pick) }
        val result = (outcome as? MatroskaTextTrackReader.Outcome.Ok)?.result ?: return
        val lang = EmbeddedTrackPicker.serverLanguage(result.track) ?: return
        val status = ShontiEmbeddedSubs.send(title, lang, filename, MatroskaTextTrackReader.toSrt(result.cues))
        if (status != "queued") return
        ShontiEmbeddedSubs.sent.add(title.key)
        NuvioToastController.show(
            "אין עדיין כתוביות בעברית. מתרגמים עכשיו את הכתוביות שבתוך הקובץ, זה לוקח כמה דקות.",
            durationMillis = 6_000L,
        )
        // watchShontiSubtitleStatus shows the progress and loads the result when it is ready.
    } catch (e: CancellationException) {
        // The stream changed or the player closed: try again next time.
        ShontiEmbeddedSubs.attempted.remove(title.key)
        throw e
    } catch (_: Exception) {
    }
}

private fun PlayerScreenRuntime.onShontiTranslationReady() {
    val selectedKey = selectedAddonSubtitleId
    val selected = SubtitleRepository.addonSubtitles.value.firstOrNull { it.selectionKey == selectedKey }
    if (selected != null && useCustomSubtitles && ShontiEmbeddedSubs.isShontiMainTrack(selected)) {
        // A new URL, so the player loads the finished file instead of the "being prepared" line.
        val freshUrl = selected.url + (if ('?' in selected.url) "&" else "?") + "ready=1"
        SubtitleRepository.replaceSubtitleUrl(selected.url, freshUrl)
        selectedAddonSubtitleId = freshUrl
        attachSelectedAddonSubtitleWithAutoSync(freshUrl)
        NuvioToastController.show("הכתוביות בעברית מוכנות ומוצגות עכשיו.", durationMillis = 5_000L)
    } else {
        NuvioToastController.show("הכתוביות בעברית מוכנות. אפשר לבחור אותן ברשימת הכתוביות.", durationMillis = 5_000L)
    }
}
