package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream

/**
 * Owner rule (2026-12-12): the "מתי יגיע לרשת?" release-dates card (TWILIGHT's add-on, inside our
 * AIOStreams or installed on its own) is always the first source whenever it returns a result.
 * Runs last, after Hebrew-first / device filter / connection fit, which would otherwise push it down
 * (it has no video, so every other ordering rule ranks it low).
 */
object ShontiReleaseCard {
    private const val CARD_NAME = "מתי יגיע לרשת"
    private const val CARD_NAME_ALT = "מתי יצא לרשת"
    private const val CHANNEL = "t.me/moviesonlinedates"

    fun isReleaseCard(stream: Stream): Boolean {
        if (stream.url != null || stream.infoHash != null || stream.ytId != null) return false
        val link = stream.externalUrl.orEmpty().lowercase()
        if (link.contains(CHANNEL)) return true
        val text = listOfNotNull(stream.name, stream.title, stream.addonName).joinToString(" ")
        return text.contains(CARD_NAME) || text.contains(CARD_NAME_ALT)
    }

    /** The card first inside its add-on, and an add-on that holds only the card first among add-ons. */
    fun pinFirst(groups: List<AddonStreams>): List<AddonStreams> {
        if (groups.isEmpty()) return groups
        var changed = false
        val inner = groups.map { group ->
            val (cards, rest) = group.streams.partition(::isReleaseCard)
            if (cards.isEmpty() || rest.isEmpty() || group.streams.first() === cards.first() && cards.size == 1) {
                group
            } else {
                changed = true
                group.copy(streams = cards + rest)
            }
        }
        val (cardOnly, others) = inner.partition { g -> g.streams.isNotEmpty() && g.streams.all(::isReleaseCard) }
        if (cardOnly.isNotEmpty() && inner.first() !in cardOnly) {
            return cardOnly + others
        }
        return if (changed) inner else groups
    }
}
