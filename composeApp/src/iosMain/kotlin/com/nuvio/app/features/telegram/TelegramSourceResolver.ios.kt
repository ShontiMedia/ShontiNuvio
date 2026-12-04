package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal actual object TelegramSourceResolver {
    private val log = Logger.withTag("TelegramResolver")
    private const val SCORE_THRESHOLD = 55
    private const val SEARCH_TIMEOUT_MS = 20_000L
    private const val MAX_RESULTS = 50
    private const val MAX_STREAMS = 15

    actual fun isSupported(): Boolean = TelegramConfig.isConfigured && TelegramClient.isAvailable

    actual fun isEnabled(): Boolean = TelegramConfig.isConfigured && TelegramRepository.isAuthenticated()

    actual suspend fun resolve(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String?,
    ): List<StreamItem> {
        if (!isEnabled()) return emptyList()
        return try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                resolveInternal(title, year, season, episode, localizedTitle)
            } ?: emptyList()
        } catch (e: Exception) {
            log.w(e) { "Telegram search error for '$title'" }
            emptyList()
        }
    }

    private suspend fun resolveInternal(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String?,
    ): List<StreamItem> {
        val queries = if (season != null && episode != null) {
            TelegramSearchMatcher.buildSeriesQueries(
                title, season, episode,
                localizedTitle = localizedTitle,
                languageCode = if (localizedTitle != null && TelegramSearchMatcher.isHebrew(localizedTitle)) "he" else "en",
            )
        } else {
            TelegramSearchMatcher.buildMovieQueries(title, year, localizedTitle = localizedTitle)
        }

        val seen = mutableSetOf<Pair<String, Long>>()
        val allMessages = mutableListOf<TelegramVideoMessage>()
        coroutineScope {
            queries.map { query ->
                async {
                    try {
                        TelegramRepository.searchVideoMessages(query, MAX_RESULTS)
                    } catch (e: Exception) {
                        log.e(e) { "Telegram search failed for query '$query'" }
                        emptyList()
                    }
                }
            }.awaitAll().flatten().forEach { msg ->
                if (seen.add(msg.fileName to msg.fileSize)) allMessages.add(msg)
            }
        }

        return allMessages
            // trailers, promos and clips: a movie under 40 minutes, an episode under 8
            .filter { msg -> msg.duration <= 0 || msg.duration >= if (season == null) 40 * 60 else 8 * 60 }
            .mapNotNull { msg ->
                val score = TelegramSearchMatcher.score(
                    fileName = msg.fileName,
                    caption = msg.caption,
                    title = title,
                    localizedTitle = localizedTitle,
                    englishTitle = null,
                    year = year,
                    season = season,
                    episode = episode,
                )
                if (score < SCORE_THRESHOLD) null else msg to score
            }
            // Hebrew-dubbed files first, so the 15-file cap never drops them, then best match,
            // then Hebrew subs, then the bigger (better) file
            .sortedWith(
                compareByDescending<Pair<TelegramVideoMessage, Int>> { TelegramSearchMatcher.isDubbed(it.first.fileName, it.first.caption) }
                    .thenByDescending { it.second }
                    .thenByDescending { TelegramSearchMatcher.HEBREW_TAGS.containsMatchIn("${it.first.fileName} ${it.first.caption}") }
                    .thenByDescending { it.first.fileSize }
            )
            .take(MAX_STREAMS)
            .map { (msg, _) ->
                val streamUrl = TelegramRepository.getStreamUrl(msg.fileId)
                val displayName = if (msg.fileName == "Default_Name.mkv" || msg.fileName == "Default_Name.mp4") {
                    msg.caption.takeIf { it.isNotBlank() } ?: msg.fileName
                } else {
                    msg.fileName
                }
                val dubbed = TelegramSearchMatcher.isDubbed(msg.fileName, msg.caption)
                val hebrew = TelegramSearchMatcher.HEBREW_TAGS.containsMatchIn("${msg.fileName} ${msg.caption}")
                val language = if (dubbed) "🗣️ מדובב" else if (hebrew) "עברית" else ""
                val details = listOf(parseQuality("${msg.fileName} ${msg.caption}"), formatBytes(msg.fileSize), language)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                StreamItem(
                    name = "Telegram",
                    title = displayName,
                    description = "$displayName\n$details",
                    url = streamUrl,
                    addonName = TelegramStreams.SOURCE_NAME,
                    addonId = TelegramStreams.SOURCE_ID,
                    behaviorHints = StreamBehaviorHints(
                        videoSize = msg.fileSize,
                        filename = msg.fileName,
                    ),
                )
            }
    }

    private fun parseQuality(raw: String): String {
        val t = raw.lowercase().replace(' ', '.')
        fun has(vararg xs: String) = xs.any { it in t }
        return when {
            has("dvdscr", "screener", ".scr.") -> "SCR"
            has(".cam.", "camrip", "hdcam", "hdts", "telesync") -> "CAM"
            has("2160", "216o", ".4k.", ".uhd.", "ultrahd") -> "4K"
            has("1080", "1o8o", "108o", "1o80", ".fhd.") -> "1080p"
            has("720", "72o") -> "720p"
            has("480", "48o") -> "480p"
            has("360", "36o") -> "360p"
            else -> "HD"
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes >= 1_000_000_000 -> "${fixed(bytes / 1_000_000_000.0, 2)} GB"
        bytes >= 1_000_000 -> "${fixed(bytes / 1_000_000.0, 1)} MB"
        else -> "${fixed(bytes / 1_000.0, 0)} KB"
    }
}

internal fun fixed(value: Double, decimals: Int): String {
    var scale = 1L
    repeat(decimals) { scale *= 10 }
    val rounded = kotlin.math.round(value * scale).toLong()
    if (decimals == 0) return rounded.toString()
    return "${rounded / scale}.${(rounded % scale).toString().padStart(decimals, '0')}"
}
