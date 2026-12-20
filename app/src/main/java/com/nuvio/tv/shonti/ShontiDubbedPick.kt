package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.features.telegram.TelegramSearchMatcher

/**
 * Owner rule (2026-12-18): when Telegram (ours, Stremiogram, StreamGram, ...) has a Hebrew-dubbed file, ONE of them,
 * the best fit for this device, is shown first in the sources list (after the "מתי יגיע לרשת?" card). After it
 * comes the usual order: debrid, free, and all the other Telegram files at the end.
 *
 * Best fit: a file this device plays without trouble ([fits]), the sharpest one up to the screen's height
 * ([maxLines], 1080 when unknown), then the smallest one above it, CAM / screener last; ties keep list order.
 */
object ShontiDubbedPick {
    private fun lines(stream: Stream): Int {
        val file = stream.behaviorHints?.filename ?: stream.description.orEmpty()
        val caption = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
        return when (TelegramSearchMatcher.quality(file, caption)) {
            "4K" -> 2160
            "1080p" -> 1080
            "720p", "HD" -> 720
            "480p" -> 480
            "360p" -> 360
            "240p" -> 240
            else -> 0 // CAM / SCR
        }
    }

    private fun yearText(stream: Stream): String =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename).joinToString(" ")

    fun best(streams: List<Stream>, maxLines: Int, fits: (Stream) -> Boolean): Stream? {
        // Owner 2026-12-20: the channel's own episode ("ערוצי ישראל") stays first; no Telegram file is pinned above it.
        if (streams.any(ShontiSourceTiers::isIlVod)) return null
        val dubbed0 = streams.filter { !ShontiReleaseCard.isReleaseCard(it) && ShontiSourceTiers.isDubbedTelegram(it) }
        if (dubbed0.isEmpty()) return null
        // Not another film of the same name: the file's year must match the year the other sources agree on.
        val expected = ShontiYearGuard.expectedYear(
            streams.filter { !ShontiReleaseCard.isReleaseCard(it) && !ShontiSourceTiers.isTelegram(it) }.map(::yearText),
        )
        val dubbed = dubbed0.filterNot { ShontiYearGuard.isOtherFilm(yearText(it), expected) }
        if (dubbed.isEmpty()) return null
        val pool = dubbed.filter(fits).ifEmpty { dubbed }
        val limit = if (maxLines > 0) maxLines else 1080
        return pool.withIndex().sortedWith(
            compareBy<IndexedValue<Stream>> {
                val l = lines(it.value)
                when { l == 0 -> 2; l <= limit -> 0; else -> 1 }
            }.thenBy {
                val l = lines(it.value)
                if (l <= limit) -l else l
            }.thenBy { it.index }
        ).first().value
    }

    /** [streams] with the [best] dubbed Telegram file moved up, below any release-dates cards. */
    fun pinFirst(streams: List<Stream>, maxLines: Int, fits: (Stream) -> Boolean): List<Stream> {
        val target = best(streams, maxLines, fits) ?: return streams
        val index = streams.indexOf(target)
        val rest = streams.filterIndexed { i, _ -> i != index }
        val cards = rest.takeWhile(ShontiReleaseCard::isReleaseCard)
        if (index == cards.size) return streams
        return cards + target + rest.drop(cards.size)
    }
}
