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
    private const val MAX_FALLBACK_CHANNELS = 4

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

        val scored = scoreMessages(allMessages, title, year, season, episode, localizedTitle)
            .ifEmpty {
                // Nothing names the show: look inside channels named for it, whose posts often say only "פרק 5".
                if (season != null && episode != null) seriesChannelFallback(title, localizedTitle, season, episode, mutableSetOf())
                else emptyList()
            }
            .ifEmpty {
                // ShontiNuvio: still nothing in the user's chats: one free search across all public channels.
                val publicQuery = queries.firstOrNull()
                if (publicQuery == null) emptyList()
                else scoreMessages(
                    runCatching { TelegramRepository.searchPublicVideoPosts(publicQuery) }.getOrDefault(emptyList()),
                    title, year, season, episode, localizedTitle,
                )
            }
        return buildStreams(scored)
    }

    private fun scoreMessages(
        messages: List<TelegramVideoMessage>,
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String?,
    ): List<Pair<TelegramVideoMessage, Int>> {
        return messages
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
    }

    private suspend fun buildStreams(scored: List<Pair<TelegramVideoMessage, Int>>): List<Stream> {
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
                val streamUrl = TelegramRepository.getStreamUrl(msg.fileId)
                val displayName = if (msg.fileName == "Default_Name.mkv" || msg.fileName == "Default_Name.mp4")
                    msg.caption.takeIf { it.isNotBlank() } ?: msg.fileName
                else msg.fileName
                val quality = TelegramSearchMatcher.quality(msg.fileName, msg.caption)
                val language = TelegramSearchMatcher.languageLabel(msg.fileName, msg.caption)
                // Shonti (owner 2026-12-18): a fuller card, like Stremiogram's: quality | language, file, size + date,
                // the channel's name and the post's text.
                val publicTag = if (msg.isPublicPost) com.nuvio.tv.shonti.heEn("🌐 ערוץ ציבורי", "🌐 Public channel") else ""
                val headline = listOf(quality, language, publicTag).filter { it.isNotBlank() }.joinToString(" | ")
                val sizeDate = listOfNotNull(
                    formatBytes(msg.fileSize).takeIf { it.isNotBlank() }?.let { "💾 $it" },
                    msg.date.takeIf { it > 0 }?.let { "📅 " + postDate.format(java.util.Date(it * 1000L)) },
                ).joinToString("  ")
                val channel = TelegramRepository.chatTitle(msg.chatId).takeIf { it.isNotBlank() }?.let { "📣 $it" }
                val captionLines = msg.caption.lines().map { it.trim() }.filter { it.isNotEmpty() && it != displayName }.take(3)
                val card = (listOf("📁 $displayName", sizeDate, channel.orEmpty()) + captionLines)
                    .filter { it.isNotBlank() }.joinToString("\n")

                Stream(
                    name = if (headline.isBlank()) "Telegram" else "Telegram\n$headline",
                    title = displayName,
                    description = card,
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

    private suspend fun seriesChannelFallback(
        title: String,
        localizedTitle: String?,
        season: Int,
        episode: Int,
        seen: MutableSet<Pair<String, Long>>
    ): List<Pair<TelegramVideoMessage, Int>> {
        val titles = listOf(localizedTitle, title).filterNotNull().filter { it.isNotBlank() }.distinct()
        val channels = LinkedHashMap<Long, Int>()
        for (name in titles) {
            for ((chatId, chatTitle) in TelegramRepository.findChatsByTitle(name)) {
                val channelSeason = TelegramSearchMatcher.seriesChannelSeason(chatTitle, titles) ?: continue
                channels.putIfAbsent(chatId, channelSeason)
                if (channels.size >= MAX_FALLBACK_CHANNELS) break
            }
        }
        if (channels.isEmpty()) return emptyList()
        val s2 = season.toString().padStart(2, '0')
        val e2 = episode.toString().padStart(2, '0')
        val queries = listOf("S${s2}E$e2", "ע$season פ$episode", "עונה $season פרק $episode", "פרק $episode", "E$e2", "")
        val found = mutableListOf<Pair<TelegramVideoMessage, Int>>()
        coroutineScope {
            channels.map { (chatId, channelSeason) ->
                async {
                    val hits = mutableListOf<Pair<TelegramVideoMessage, Int>>()
                    for (query in queries) {
                        val messages = TelegramRepository.searchChatVideos(chatId, query, if (query.isEmpty()) 100 else 50)
                        messages
                            .filter { it.duration <= 0 || it.duration >= 8 * 60 }
                            .forEach { msg ->
                                val score = TelegramSearchMatcher.channelEpisodeScore(msg.fileName, msg.caption, season, episode, channelSeason)
                                if (score >= SCORE_THRESHOLD) hits.add(msg to score)
                            }
                        if (hits.isNotEmpty()) break
                    }
                    hits
                }
            }.awaitAll().flatten().forEach { hit ->
                if (seen.add(hit.first.fileName to hit.first.fileSize)) found.add(hit)
            }
        }
        Log.d(TAG, "Series channel fallback: ${channels.size} channels, ${found.size} files")
        return found
    }

    private val postDate get() = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.US)

    private fun formatBytes(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        else -> "%.0f KB".format(bytes / 1_000.0)
    }
}
