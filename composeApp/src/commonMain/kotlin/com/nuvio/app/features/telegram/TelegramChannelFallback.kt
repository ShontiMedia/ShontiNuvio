package com.nuvio.app.features.telegram

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * ShontiNuvio: when no Telegram file names the show, look inside chats named for it ("הבריחה", "הבריחה עונה 2
 * מתורגם"), whose posts often say only "פרק 5". Idea from StreamGram's series-channel fallback (ported, not copied).
 */
internal object TelegramChannelFallback {
    private const val MAX_CHANNELS = 4
    private const val MIN_SCORE = 55

    suspend fun search(
        title: String,
        localizedTitle: String?,
        season: Int,
        episode: Int,
        findChats: suspend (String) -> List<Pair<Long, String>>,
        searchChat: suspend (chatId: Long, query: String, limit: Int) -> List<TelegramVideoMessage>,
    ): List<Pair<TelegramVideoMessage, Int>> {
        val titles = listOfNotNull(localizedTitle, title).filter { it.isNotBlank() }.distinct()
        val channels = LinkedHashMap<Long, Int>()
        for (name in titles) {
            for ((chatId, chatTitle) in findChats(name)) {
                if (channels.size >= MAX_CHANNELS) break
                val channelSeason = TelegramSearchMatcher.seriesChannelSeason(chatTitle, titles) ?: continue
                if (chatId !in channels) channels[chatId] = channelSeason
            }
        }
        if (channels.isEmpty()) return emptyList()
        val s2 = season.toString().padStart(2, '0')
        val e2 = episode.toString().padStart(2, '0')
        val queries = listOf("S${s2}E$e2", "ע$season פ$episode", "עונה $season פרק $episode", "פרק $episode", "E$e2", "")
        val seen = mutableSetOf<Pair<String, Long>>()
        val found = mutableListOf<Pair<TelegramVideoMessage, Int>>()
        coroutineScope {
            channels.map { (chatId, channelSeason) ->
                async {
                    val hits = mutableListOf<Pair<TelegramVideoMessage, Int>>()
                    for (query in queries) {
                        searchChat(chatId, query, if (query.isEmpty()) 100 else 50)
                            .filter { it.duration <= 0 || it.duration >= 8 * 60 }
                            .forEach { msg ->
                                val score = TelegramSearchMatcher.channelEpisodeScore(msg.fileName, msg.caption, season, episode, channelSeason)
                                if (score >= MIN_SCORE) hits.add(msg to score)
                            }
                        if (hits.isNotEmpty()) break
                    }
                    hits
                }
            }.awaitAll().flatten().forEach { hit ->
                if (seen.add(hit.first.fileName to hit.first.fileSize)) found.add(hit)
            }
        }
        return found
    }
}
