package com.nuvio.tv.features.telegram

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio: plugs the viewer's own Telegram account into the stream search as one more source,
 * next to the add-ons. Only active after the viewer connected Telegram in the Shonti settings.
 */
@Singleton
class TelegramStreams @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    private data class Title(val name: String, val year: Int?, val hebrew: String?)

    private val titles = ConcurrentHashMap<String, Title>()

    fun sources(type: String, videoId: String, season: Int?, episode: Int?): List<ServerStreamSource> {
        if (!TelegramConfig.isConfigured || !TelegramRepository.isAuthenticated()) return emptyList()
        val imdbId = IMDB_ID.find(videoId)?.value ?: return emptyList()
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        if (isSeries && (season == null || episode == null)) return emptyList()
        return listOf(
            ServerStreamSource(SOURCE_NAME, preferred = false) {
                val title = title(imdbId, isSeries) ?: return@ServerStreamSource emptyList()
                TelegramSourceResolver.resolve(
                    title = title.name,
                    year = title.year.takeIf { !isSeries },
                    season = season.takeIf { isSeries },
                    episode = episode.takeIf { isSeries },
                    localizedTitle = title.hebrew
                )
            }
        )
    }

    private suspend fun title(imdbId: String, isSeries: Boolean): Title? {
        titles[imdbId]?.let { return it }
        return withContext(Dispatchers.IO) {
            val kind = if (isSeries) "series" else "movie"
            val meta = json("https://v3-cinemeta.strem.io/meta/$kind/$imdbId.json")?.optJSONObject("meta")
            val name = meta?.optString("name").orEmpty().trim()
            if (name.isEmpty()) return@withContext null
            val year = YEAR.find(meta?.optString("releaseInfo").orEmpty().ifEmpty { meta?.optString("year").orEmpty() })
                ?.value?.toIntOrNull()
            Title(name, year, hebrewTitle(imdbId, isSeries)).also { titles[imdbId] = it }
        }
    }

    private fun hebrewTitle(imdbId: String, isSeries: Boolean): String? {
        val key = BuildConfig.TMDB_API_KEY.trim().ifEmpty { return null }
        val found = json(
            "https://api.themoviedb.org/3/find/$imdbId?api_key=$key&external_source=imdb_id&language=he-IL"
        ) ?: return null
        val first = found.optJSONArray(if (isSeries) "tv_results" else "movie_results")?.optJSONObject(0)
        val title = first?.optString(if (isSeries) "name" else "title").orEmpty().trim()
        return title.takeIf { it.isNotEmpty() && TelegramSearchMatcher.isHebrew(it) }
    }

    private fun json(url: String): JSONObject? = try {
        okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()?.let { JSONObject(it) }
        }
    } catch (e: Exception) {
        Log.w(TAG, "title lookup failed", e)
        null
    }

    companion object {
        const val SOURCE_NAME = "Telegram"

        /** Source chip names for screens that list sources before the search answers. */
        fun sourceNames(videoId: String): List<String> =
            if (TelegramConfig.isConfigured && TelegramRepository.isAuthenticated() && IMDB_ID.containsMatchIn(videoId)) {
                listOf(SOURCE_NAME)
            } else {
                emptyList()
            }
        private const val TAG = "TelegramStreams"
        private val IMDB_ID = Regex("""tt\d{5,}""")
        private val YEAR = Regex("""(19|20)\d{2}""")
    }
}
