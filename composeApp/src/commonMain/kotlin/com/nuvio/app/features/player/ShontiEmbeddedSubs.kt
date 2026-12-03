package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.player.embeddedsubs.EmbeddedTrackPicker
import com.nuvio.app.features.player.embeddedsubs.MatroskaTextTrackReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
    const val POLL_EVERY_MS = 30_000L
    const val POLL_MAX = 30

    /** Titles tried in this app run (one try per title: the server keeps the result for everyone). */
    val attempted = mutableSetOf<String>()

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

    suspend fun ready(title: Title): Boolean {
        val json = getJson(BASE + "?key=" + title.key.replace(":", "%3A")) ?: return false
        return json["ready"]?.jsonPrimitive?.booleanOrNull == true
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
        NuvioToastController.show(
            "אין עדיין כתוביות בעברית. מתרגמים עכשיו את הכתוביות שבתוך הקובץ, זה לוקח כמה דקות.",
            durationMillis = 6_000L,
        )
        repeat(ShontiEmbeddedSubs.POLL_MAX) {
            delay(ShontiEmbeddedSubs.POLL_EVERY_MS)
            if (activeSourceUrl != streamUrl) return
            if (ShontiEmbeddedSubs.ready(title)) {
                onEmbeddedTranslationReady()
                return
            }
        }
    } catch (e: CancellationException) {
        // The stream changed or the player closed: try again next time.
        ShontiEmbeddedSubs.attempted.remove(title.key)
        throw e
    } catch (_: Exception) {
    }
}

private fun PlayerScreenRuntime.onEmbeddedTranslationReady() {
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
