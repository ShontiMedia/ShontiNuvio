package com.nuvio.app.features.telegram

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.servers.ServerStreamSource
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * ShontiNuvio: the viewer's own Telegram account as one more stream source next to the add-ons.
 * Only active after the viewer connected Telegram (Settings > Integrations > Telegram).
 */
internal object TelegramStreams {
    const val SOURCE_NAME = "Telegram"
    const val SOURCE_ID = "telegram_native"

    private data class Title(val name: String, val year: Int?, val hebrew: String?)

    private val titles = mutableMapOf<String, Title>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val IMDB_ID = Regex("""tt\d{5,}""")
    private val EPISODE_SUFFIX = Regex(""":\d+:\d+$""")
    private val YEAR = Regex("""(19|20)\d{2}""")

    fun sources(type: String, videoId: String, season: Int?, episode: Int?): List<ServerStreamSource> {
        if (!TelegramSourceResolver.isEnabled()) return emptyList()
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        if (isSeries && (season == null || episode == null)) return emptyList()
        val contentId = if (isSeries) videoId.replace(EPISODE_SUFFIX, "") else videoId
        if (contentId.isBlank()) return emptyList()
        return listOf(
            ServerStreamSource(addonId = SOURCE_ID, addonName = SOURCE_NAME, preferred = false) {
                val title = title(type, contentId, videoId, isSeries) ?: return@ServerStreamSource emptyList()
                TelegramSourceResolver.resolve(
                    title = title.name,
                    year = title.year.takeIf { !isSeries },
                    season = season.takeIf { isSeries },
                    episode = episode.takeIf { isSeries },
                    localizedTitle = title.hebrew,
                )
            }
        )
    }

    /** The title the viewer opened is in the meta cache (any catalog); its IMDb id adds the English name. */
    private suspend fun title(type: String, contentId: String, videoId: String, isSeries: Boolean): Title? {
        titles[contentId]?.let { return it }
        val meta = sequenceOf(type, if (isSeries) "series" else "movie", if (isSeries) "tv" else "movie")
            .distinct()
            .firstNotNullOfOrNull { t -> runCatching { MetaDetailsRepository.peek(t, contentId) }.getOrNull() }
        val imdbId = meta?.imdbId?.takeIf { IMDB_ID.matches(it) }
            ?: IMDB_ID.find(contentId)?.value
            ?: IMDB_ID.find(videoId)?.value
        val cinemeta = imdbId?.let {
            fetch("https://v3-cinemeta.strem.io/meta/${if (isSeries) "series" else "movie"}/$it.json")
                ?.get("meta")?.let { m -> runCatching { m.jsonObject }.getOrNull() }
        }
        val metaName = meta?.name?.trim().orEmpty()
        val english = cinemeta?.str("name").orEmpty().trim()
            .ifEmpty { metaName.takeIf { it.isNotEmpty() && !TelegramSearchMatcher.isHebrew(it) }.orEmpty() }
        val hebrew = metaName.takeIf { TelegramSearchMatcher.isHebrew(it) }
            ?: imdbId?.let { hebrewTitle(it, isSeries) }
        val name = english.ifEmpty { hebrew.orEmpty() }
        if (name.isEmpty()) return null
        val year = YEAR.find(meta?.releaseInfo.orEmpty())?.value?.toIntOrNull()
            ?: YEAR.find(cinemeta?.str("releaseInfo").orEmpty().ifEmpty { cinemeta?.str("year").orEmpty() })?.value?.toIntOrNull()
        return Title(name, year, hebrew?.takeIf { it != name }).also { titles[contentId] = it }
    }

    private suspend fun hebrewTitle(imdbId: String, isSeries: Boolean): String? {
        val key = TmdbSettingsRepository.effectiveApiKey().trim().ifEmpty { return null }
        val found = fetch("https://api.themoviedb.org/3/find/$imdbId?api_key=$key&external_source=imdb_id&language=he-IL")
            ?: return null
        val first = runCatching { found[if (isSeries) "tv_results" else "movie_results"]?.jsonArray?.firstOrNull()?.jsonObject }
            .getOrNull() ?: return null
        val title = first.str(if (isSeries) "name" else "title").orEmpty().trim()
        return title.takeIf { it.isNotEmpty() && TelegramSearchMatcher.isHebrew(it) }
    }

    private suspend fun fetch(url: String): JsonObject? = runCatching {
        json.parseToJsonElement(httpGetText(url)).jsonObject
    }.getOrNull()

    private fun JsonObject.str(key: String): String? = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
}
