package com.nuvio.tv.features.telegram

import android.util.Log
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal object TelegramSourceResolver {
    private const val TAG = "TelegramResolver"
    private const val SCORE_THRESHOLD = 55
    private const val SEARCH_TIMEOUT_MS = 20_000L
    private const val MAX_RESULTS = 100
    private const val MAX_STREAMS = 15

    fun isEnabled(): Boolean = TelegramRepository.isAuthenticated()

    suspend fun resolve(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String? = null
    ): List<Stream> {
        if (!isEnabled()) return emptyList()

        return try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                resolveInternal(title, year, season, episode, localizedTitle)
            } ?: emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Telegram search error for $title", e)
            emptyList()
        }
    }

    private suspend fun resolveInternal(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String?
    ): List<Stream> {
        val queries = if (season != null && episode != null)
            TelegramSearchMatcher.buildSeriesQueries(
                title, season, episode,
                localizedTitle = localizedTitle,
            )
        else
            TelegramSearchMatcher.buildMovieQueries(title, year, localizedTitle = localizedTitle)

        val seen = mutableSetOf<Pair<String, Long>>()
        val allMessages = mutableListOf<TelegramVideoMessage>()

        coroutineScope {
            queries.map { query ->
                async {
                    try {
                        TelegramRepository.searchVideoMessages(query, MAX_RESULTS)
                    } catch (e: Exception) {
                        Log.e(TAG, "Telegram search failed for query $query", e)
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
                    episode = episode
                )
                if (score < SCORE_THRESHOLD) null else msg to score
            }
            // Hebrew-dubbed files first (the 15-file cap never drops them), then Hebrew releases,
            // then best match, then quality (4K..480p, CAM/SCR low), then the bigger file.
            .sortedWith(
                compareByDescending<Pair<TelegramVideoMessage, Int>> { TelegramSearchMatcher.isDubbed(it.first.fileName, it.first.caption) }
                    .thenByDescending { TelegramSearchMatcher.isHebrewRelease(it.first.fileName, it.first.caption) }
                    .thenByDescending { it.second }
                    .thenBy { TelegramSearchMatcher.qualityRank(TelegramSearchMatcher.quality(it.first.fileName, it.first.caption)) }
                    .thenByDescending { it.first.fileSize }
            )
            .take(MAX_STREAMS)
            .map { (msg, _) ->
                val streamUrl = TelegramRepository.getStreamUrl(msg.fileId)
                val displayName = if (msg.fileName == "Default_Name.mkv" || msg.fileName == "Default_Name.mp4")
                    msg.caption.takeIf { it.isNotBlank() } ?: msg.fileName
                else msg.fileName
                val quality = TelegramSearchMatcher.quality(msg.fileName, msg.caption)
                val language = TelegramSearchMatcher.languageLabel(msg.fileName, msg.caption)
                val details = listOf(quality, formatBytes(msg.fileSize), language)
                    .filter { it.isNotBlank() }.joinToString(" · ")

                Stream(
                    name = "Telegram",
                    title = displayName,
                    description = "$displayName\n$details",
                    url = streamUrl,
                    ytId = null,
                    infoHash = null,
                    fileIdx = null,
                    externalUrl = null,
                    behaviorHints = StreamBehaviorHints(
                        notWebReady = false,
                        bingeGroup = "telegram|$quality",
                        countryWhitelist = null,
                        proxyHeaders = null,
                        videoSize = msg.fileSize,
                        filename = msg.fileName
                    ),
                    addonName = "Telegram",
                    addonLogo = null,
                    quality = quality
                )
            }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        else -> "%.0f KB".format(bytes / 1_000.0)
    }
}
