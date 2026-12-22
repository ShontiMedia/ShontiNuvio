package com.nuvio.tv.data.trailer

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * ShontiNuvio: trailers straight from IMDb's own video CDN (signed MP4 / HLS), no YouTube.
 *
 * Our in-app trailers come from YouTube, which pauses the device after 429s or bot checks; official
 * Nuvio covers that with a private trailer server we don't have. IMDb hosts the official trailer of
 * most titles itself, so it keeps trailers (button and autoplay) working while YouTube is paused.
 * Same lookup as the SlyGuy Trailers / IMDb Trailers Kodi add-ons: IMDb's GraphQL host answers
 * only requests that look like its own website (other hosts / headers get CloudFront 403).
 * IMDb trailers are in English, so this is a fallback after the TMDB (Hebrew-first) YouTube path.
 */
class ImdbTrailerClient(
    private val now: () -> Long = System::currentTimeMillis
) {
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private class Cached(val source: TrailerPlaybackSource?, val until: Long)
    private val cache = ConcurrentHashMap<String, Cached>()

    /** The title's latest IMDb trailer, up to [maxHeight] lines, or null. */
    suspend fun trailer(imdbId: String, maxHeight: Int): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        val id = imdbId.trim().takeIf { IMDB_ID.matches(it) } ?: return@withContext null
        val key = "$id|$maxHeight"
        cache[key]?.let { if (now() < it.until) return@withContext it.source else cache.remove(key) }
        val source = try {
            fetch(id, maxHeight)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "IMDb trailer lookup failed for $id: ${e.message}")
            return@withContext null // network trouble says nothing about the title: don't cache
        }
        val until = source?.let { expiresAtMs(it.videoUrl) }?.minus(EXPIRY_MARGIN_MS)
            ?: (now() + if (source == null) MISS_TTL_MS else HIT_TTL_MS)
        cache[key] = Cached(source, until)
        source
    }

    private fun fetch(id: String, maxHeight: Int): TrailerPlaybackSource? {
        val body = JSONObject()
            .put("query", QUERY)
            .put("variables", JSONObject().put("id", id))
            .toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(API_URL).post(body).apply {
            HEADERS.forEach { (name, value) -> header(name, value) }
        }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "IMDb answered ${response.code} for $id")
                throw IllegalStateException("HTTP ${response.code}")
            }
            val json = JSONObject(response.body?.string().orEmpty())
            val trailer = json.optJSONObject("data")?.optJSONObject("title")?.optJSONObject("latestTrailer")
                ?: return null
            val urls = trailer.optJSONArray("playbackURLs") ?: return null
            var best: Pair<Int, String>? = null
            var hls: String? = null
            for (i in 0 until urls.length()) {
                val item = urls.optJSONObject(i) ?: continue
                val url = item.optString("url").takeIf { it.startsWith("https://") } ?: continue
                when (item.optString("videoMimeType").uppercase()) {
                    "MP4" -> {
                        val height = DEFINITION_HEIGHT[item.optString("videoDefinition")] ?: continue
                        if (height <= maxHeight && (best == null || height > best.first)) best = height to url
                    }
                    "M3U8" -> if (hls == null) hls = url
                }
            }
            val url = best?.second ?: hls ?: return null
            Log.d(TAG, "IMDb trailer for $id: ${best?.first?.let { "${it}p mp4" } ?: "hls"}")
            return TrailerPlaybackSource(videoUrl = url)
        }
    }

    /** IMDb video links are signed with an "Expires=<unix seconds>" parameter. */
    private fun expiresAtMs(url: String): Long? =
        EXPIRES.find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    companion object {
        private const val TAG = "ImdbTrailer"
        private const val API_URL = "https://graphql.prod.api.imdb.a2z.com/"
        private const val QUERY =
            "query(\$id: ID!){title(id:\$id){latestTrailer{id playbackURLs{videoDefinition videoMimeType url}}}}"
        private val HEADERS = listOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
            "Accept-Language" to "en-US,en",
            "Referer" to "https://www.imdb.com/",
            "Origin" to "https://www.imdb.com",
            "x-imdb-client-name" to "imdb-web-next-localized",
        )
        private val DEFINITION_HEIGHT = mapOf(
            "DEF_1080p" to 1080, "DEF_720p" to 720, "DEF_480p" to 480, "DEF_SD" to 272,
        )
        private val IMDB_ID = Regex("^tt\\d{5,10}$")
        private val EXPIRES = Regex("[?&]Expires=(\\d+)")
        private const val EXPIRY_MARGIN_MS = 30 * 60_000L
        private const val HIT_TTL_MS = 6 * 60 * 60_000L
        private const val MISS_TTL_MS = 12 * 60 * 60_000L
    }
}
