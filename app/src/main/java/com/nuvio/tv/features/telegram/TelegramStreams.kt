package com.nuvio.tv.features.telegram

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import com.nuvio.tv.domain.repository.MetaRepository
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
    private val okHttpClient: OkHttpClient,
    private val metaRepository: MetaRepository
) {
    private data class Title(val name: String, val year: Int?, val hebrew: String?)

    private val titles = ConcurrentHashMap<String, Title>()

    fun sources(type: String, videoId: String, season: Int?, episode: Int?): List<ServerStreamSource> {
        if (!TelegramConfig.isConfigured || !TelegramRepository.isAuthenticated()) return emptyList()
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        if (isSeries && (season == null || episode == null)) return emptyList()
        val contentId = contentIdOf(videoId, isSeries)
        if (contentId.isBlank()) return emptyList()
        return listOf(
            ServerStreamSource(SOURCE_NAME, preferred = false) {
                val title = title(type, contentId, videoId, isSeries) ?: return@ServerStreamSource emptyList()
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

    /**
     * Works for any catalog: the title the viewer opened is already in the meta cache (our Hebrew
     * catalogs, tmdb:, Israeli ids), its IMDb id adds the English name from Cinemeta.
     */
    private suspend fun title(type: String, contentId: String, videoId: String, isSeries: Boolean): Title? {
        titles[contentId]?.let { return it }
        return withContext(Dispatchers.IO) {
            val meta = sequenceOf(type, if (isSeries) "series" else "movie", if (isSeries) "tv" else "movie")
                .distinct()
                .firstNotNullOfOrNull { t -> runCatching { metaRepository.getCachedMeta(t, contentId) }.getOrNull() }
            val imdbId = meta?.imdbId?.takeIf { IMDB_ID.matches(it) }
                ?: IMDB_ID.find(contentId)?.value
                ?: IMDB_ID.find(videoId)?.value
            val cinemeta = imdbId?.let {
                json("https://v3-cinemeta.strem.io/meta/${if (isSeries) "series" else "movie"}/$it.json")?.optJSONObject("meta")
            }
            val metaName = meta?.name?.trim().orEmpty()
            val english = cinemeta?.optString("name").orEmpty().trim()
                .ifEmpty { metaName.takeIf { it.isNotEmpty() && !TelegramSearchMatcher.isHebrew(it) }.orEmpty() }
            val hebrew = metaName.takeIf { TelegramSearchMatcher.isHebrew(it) }
                ?: imdbId?.let { hebrewTitle(it, isSeries) }
            val name = english.ifEmpty { hebrew.orEmpty() }
            if (name.isEmpty()) return@withContext null
            val year = YEAR.find(meta?.releaseInfo.orEmpty())?.value?.toIntOrNull()
                ?: YEAR.find(cinemeta?.optString("releaseInfo").orEmpty().ifEmpty { cinemeta?.optString("year").orEmpty() })
                    ?.value?.toIntOrNull()
            Title(name, year, hebrew?.takeIf { it != name }).also { titles[contentId] = it }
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

    /** Shonti: two title lookups (Cinemeta, TMDB) run before the Telegram search; each is capped so a slow one
     *  does not keep the stream list "still searching" for the shared client's full timeouts. */
    private val lookupClient by lazy { okHttpClient.newBuilder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build() }

    private fun json(url: String): JSONObject? = try {
        lookupClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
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
            if (TelegramConfig.isConfigured && TelegramRepository.isAuthenticated() && videoId.isNotBlank()) {
                listOf(SOURCE_NAME)
            } else {
                emptyList()
            }
        private const val TAG = "TelegramStreams"
        private val IMDB_ID = Regex("""tt\d{5,}""")
        private val EPISODE_SUFFIX = Regex(""":\d+:\d+$""")

        /** A series episode id is "<show id>:<season>:<episode>"; the show id is what the meta cache holds. */
        private fun contentIdOf(videoId: String, isSeries: Boolean): String =
            if (isSeries) videoId.replace(EPISODE_SUFFIX, "") else videoId
        private val YEAR = Regex("""(19|20)\d{2}""")
    }
}
