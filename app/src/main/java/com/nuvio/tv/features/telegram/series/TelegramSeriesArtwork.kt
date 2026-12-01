package com.nuvio.tv.features.telegram.series

import android.util.Log
import com.nuvio.tv.BuildConfig
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * ShontiNuvio: poster, backdrop and summary for a Telegram series. TMDB first (Hebrew names work), then Cinemeta
 * for English names when the build has no TMDB key, and the channel's own photo when neither knows the show.
 */
class TelegramSeriesArtwork(private val http: OkHttpClient) {
    data class Found(
        val tmdbId: Int?,
        val poster: String?,
        val background: String?,
        val overview: String?,
        val year: Int?
    )

    /** Tries the display name first, then each keyword ("הכבוד של אשרף", "Eşref"). */
    suspend fun lookup(name: String, keywords: List<String>): Found? = withContext(Dispatchers.IO) {
        val queries = (listOf(name) + keywords).map { it.trim() }.filter { it.length >= 2 }.distinct()
        queries.firstNotNullOfOrNull(::tmdb) ?: queries.filterNot(TelegramEpisodeParserHebrew::isHebrew).firstNotNullOfOrNull(::cinemeta)
    }

    private fun tmdb(query: String): Found? {
        val key = BuildConfig.TMDB_API_KEY.trim().ifEmpty { return null }
        val result = json(
            "https://api.themoviedb.org/3/search/tv?api_key=$key&language=he-IL&include_adult=false&query=${encode(query)}"
        )?.optJSONArray("results")?.optJSONObject(0) ?: return null
        val poster = result.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$TMDB_IMAGES/w500$it" }
        val background = result.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$TMDB_IMAGES/w1280$it" }
        return Found(
            tmdbId = result.optInt("id").takeIf { it > 0 },
            poster = poster,
            background = background,
            overview = result.optString("overview").takeIf { it.isNotBlank() },
            year = result.optString("first_air_date").take(4).toIntOrNull()
        ).takeIf { poster != null || background != null }
    }

    private fun cinemeta(query: String): Found? {
        val first = json("https://v3-cinemeta.strem.io/catalog/series/top/search=${encode(query)}.json")
            ?.optJSONArray("metas")?.optJSONObject(0) ?: return null
        val id = first.optString("id").takeIf { it.startsWith("tt") }
        val meta = id?.let { json("https://v3-cinemeta.strem.io/meta/series/$it.json")?.optJSONObject("meta") }
        val poster = (meta ?: first).optString("poster").takeIf { it.startsWith("http") }
        return Found(
            tmdbId = null,
            poster = poster,
            background = meta?.optString("background")?.takeIf { it.startsWith("http") },
            overview = meta?.optString("description")?.takeIf { it.isNotBlank() },
            year = (meta ?: first).optString("releaseInfo").take(4).toIntOrNull()
        ).takeIf { poster != null }
    }

    private fun json(url: String): JSONObject? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()?.let(::JSONObject)
        }
    } catch (e: Exception) {
        Log.w("TelegramSeries", "artwork lookup failed", e)
        null
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val TMDB_IMAGES = "https://image.tmdb.org/t/p"
    }
}

private object TelegramEpisodeParserHebrew {
    fun isHebrew(text: String): Boolean = text.any { it.code in 0x0590..0x05FF }
}
