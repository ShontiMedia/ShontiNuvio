package com.nuvio.app.features.streams

/**
 * Owner rule (2026-12-12): the "מתי יגיע לרשת?" release-dates card (TWILIGHT's add-on, inside our
 * AIOStreams or installed on its own) is always the first source whenever it returns a result.
 * It has no video, so smart sorting would otherwise rank it last.
 */
internal object ShontiReleaseCard {
    private const val CARD_NAME = "מתי יגיע לרשת"
    private const val CARD_NAME_ALT = "מתי יצא לרשת"
    private const val CHANNEL = "t.me/moviesonlinedates"

    fun isReleaseCard(stream: StreamItem): Boolean {
        if (stream.url != null || stream.infoHash != null || stream.ytId != null || stream.nzbUrl != null) return false
        if (stream.externalUrl.orEmpty().lowercase().contains(CHANNEL)) return true
        val text = listOfNotNull(stream.name, stream.title, stream.addonName).joinToString(" ")
        return text.contains(CARD_NAME) || text.contains(CARD_NAME_ALT)
    }

    /** Release cards first, everything else in its order. Same list when nothing moves. */
    fun pinFirst(streams: List<StreamItem>): List<StreamItem> {
        if (streams.size < 2) return streams
        val (cards, rest) = streams.partition(::isReleaseCard)
        if (cards.isEmpty() || streams.subList(0, cards.size) == cards) return streams
        return cards + rest
    }
}
