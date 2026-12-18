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

    fun isReleaseCard(stream: StreamItem): Boolean {
        if (stream.url != null || stream.infoHash != null || stream.ytId != null || stream.nzbUrl != null) return false
        if (stream.externalUrl.orEmpty().lowercase().contains(CHANNEL)) return true
        val text = listOfNotNull(stream.name, stream.title, stream.addonName).joinToString(" ")
        return text.contains(CARD_NAME) || text.contains(CARD_NAME_ALT)
    }

    /** The card in English when the app isn't Hebrew; any other stream unchanged. */
    fun localized(stream: StreamItem): StreamItem {
        if (com.nuvio.app.shonti.ShontiLang.isHebrew || !isReleaseCard(stream)) return stream
        return stream.copy(
            name = english(stream.name), title = english(stream.title), description = english(stream.description),
            addonName = english(stream.addonName) ?: stream.addonName,
        )
    }

    /**
     * Release cards first, everything else in its order. Same list when nothing moves. Two Shonti debrid add-ons
     * (e.g. "Shonti Debrid" and "Shonti Debrid (1080p Max)") each send the card, so the "All" list keeps only one.
     */
    fun pinFirst(streams: List<StreamItem>): List<StreamItem> {
        if (streams.size < 2) return streams
        val (cards, rest) = streams.partition(::isReleaseCard)
        if (cards.isEmpty() || (cards.size == 1 && streams.first() === cards.first())) return streams
        return cards.take(1) + rest
    }
}
