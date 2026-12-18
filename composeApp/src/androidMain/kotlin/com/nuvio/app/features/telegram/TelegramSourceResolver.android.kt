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
    private const val MAX_RESULTS = 100
    private const val MAX_STREAMS = 15

    actual fun isSupported(): Boolean = TelegramConfig.isConfigured

    actual fun isEnabled(): Boolean = TelegramConfig.isConfigured && TelegramRepository.isAuthenticated()

    actual fun playbackUrl(url: String): String {
        TelegramLocalUrls.fileId(url)?.let {
            if (!isSupported()) return url
            // Off the main thread: the proxy may have to start (it starts on the first Telegram video).
            return runCatching {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { TelegramStreamingProxy.refreshUrl(url) }
            }.getOrDefault(url)
        }
        TelegramLocalUrls.livePath(url)?.let { path ->
            return runCatching {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    com.nuvio.app.features.telegram.live.TelegramLiveServer.start()
                    "http://127.0.0.1:${com.nuvio.app.features.telegram.live.TelegramLiveServer.port}$path"
                }
            }.getOrDefault(url)
        }
        return url
    }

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

        val scored = allMessages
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
            .ifEmpty {
                // Nothing names the show: look inside channels named for it, whose posts often say only "פרק 5".
                if (season != null && episode != null) {
                    TelegramChannelFallback.search(
                        title, localizedTitle, season, episode,
                        findChats = { TelegramRepository.findChatsByTitle(it) },
                        searchChat = { chatId, query, limit -> TelegramRepository.searchChatVideos(chatId, query, limit) },
                    )
                } else {
                    emptyList()
                }
            }
            .ifEmpty {
                // ShontiNuvio: still nothing in the user's chats: one free search across all public channels.
                val publicQuery = queries.firstOrNull()
                if (publicQuery == null) emptyList()
                else runCatching { TelegramRepository.searchPublicVideoPosts(publicQuery) }.getOrDefault(emptyList())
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
            }

        return scored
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
                val streamUrl = TelegramRepository.getStreamUrl(msg.fileId, msg.remoteId)
                val displayName = if (msg.fileName == "Default_Name.mkv" || msg.fileName == "Default_Name.mp4") {
                    msg.caption.takeIf { it.isNotBlank() } ?: msg.fileName
                } else {
                    msg.fileName
                }
                val language = TelegramSearchMatcher.languageLabel(msg.fileName, msg.caption)
                val details = listOf(TelegramSearchMatcher.quality(msg.fileName, msg.caption), formatBytes(msg.fileSize), language,
                    if (msg.isPublicPost) com.nuvio.app.shonti.heEn("🌐 ערוץ ציבורי", "🌐 Public channel") else "")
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
                        bingeGroup = "telegram|${TelegramSearchMatcher.quality(msg.fileName, msg.caption)}",
                        videoSize = msg.fileSize,
                        filename = msg.fileName,
                    ),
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
