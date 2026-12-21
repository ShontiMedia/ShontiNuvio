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

    /** English mode (owner 2026-12-13): the card's Hebrew text (TWILIGHT's add-on) in English when the app isn't Hebrew. */
    private val ENGLISH = listOf(
        "⚠️ אזהרה! טרם יצאו קבצים רשמיים - המקורות עלולים להכיל תכנים לא נכונים או באיכות נמוכה!" to
            "⚠️ Warning! No official release yet - sources may be wrong or low quality!",
        "מתי יגיע לרשת?" to "When will it be online?",
        "מתי יצא לרשת?" to "When will it be online?",
        "מתי יגיע לרשת" to "When will it be online",
        "מתי יצא לרשת" to "When will it be online",
        "תאריך יציאה לקולנוע" to "In cinemas",
        "תאריך יציאה לרשת" to "Online release",
        "יפורסם בהמשך" to "to be announced",
        "(הודלף)" to "(leaked)",
        "הודלף" to "leaked",
        "אזהרה" to "Warning",
    )

    fun english(text: String?): String? {
        if (text == null || !text.any { it in '\u05D0'..'\u05EA' }) return text
        var out: String = text
        ENGLISH.forEach { (he, en) -> out = out.replace(he, en) }
        return out
    }

    fun isReleaseCard(stream: Stream): Boolean {
        if (stream.url != null || stream.infoHash != null || stream.ytId != null) return false
        val link = stream.externalUrl.orEmpty().lowercase()
        if (link.contains(CHANNEL)) return true
        val text = listOfNotNull(stream.name, stream.title, stream.addonName).joinToString(" ")
        return text.contains(CARD_NAME) || text.contains(CARD_NAME_ALT)
    }

    private fun localized(groups: List<AddonStreams>): List<AddonStreams> {
        if (ShontiLang.isHebrew || groups.none { g -> g.streams.any(::isReleaseCard) }) return groups
        return groups.map { group ->
            if (group.streams.none(::isReleaseCard)) group else group.copy(
                addonName = english(group.addonName) ?: group.addonName,
                streams = group.streams.map { s ->
                    if (!isReleaseCard(s)) s else s.copy(
                        name = english(s.name), title = english(s.title), description = english(s.description),
                        addonName = english(s.addonName) ?: s.addonName,
                    )
                },
            )
        }
    }

    /**
     * Owner 2026-12-21: a user with several of our AIOStreams (debrid, mobile, free) got the card once from
     * each. Keep only the first card (groups arrive debrid first) and drop an add-on left with nothing.
     */
    fun onlyOnce(groups: List<AddonStreams>): List<AddonStreams> {
        if (groups.sumOf { g -> g.streams.count(::isReleaseCard) } <= 1) return groups
        var seen = false
        return groups.mapNotNull { group ->
            if (group.streams.none(::isReleaseCard)) return@mapNotNull group
            val kept = group.streams.filter { s ->
                if (!isReleaseCard(s)) true else if (seen) false else { seen = true; true }
            }
            when {
                kept.isEmpty() -> null
                kept.size == group.streams.size -> group
                else -> group.copy(streams = kept)
            }
        }
    }

    /** The card once, first inside its add-on, and an add-on that holds only the card first among add-ons. */
    fun pinFirst(input: List<AddonStreams>): List<AddonStreams> {
        if (input.isEmpty()) return input
        val groups = localized(onlyOnce(input))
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
