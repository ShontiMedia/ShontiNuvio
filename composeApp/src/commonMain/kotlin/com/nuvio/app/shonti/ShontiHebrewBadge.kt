package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.USENET_BADGE_STYLE_LABEL

/**
 * ShontiNuvio: a built-in "עברית" badge on sources whose release carries Hebrew subtitles or dubbing
 * (HebSub, Hebrew, מתורגם, מדובב...), shown even without an imported badge pack.
 */
object ShontiHebrewBadge {
    private val HEBREW = Regex(
        """(?i)(heb[\s._-]?subs?|\bhebrew\b|\bheb\b|מתורגם|תרגום|כתוביות|מדובב|דיבוב|עברית|🇮🇱)"""
    )
    private val BADGE_HE = StreamBadge(
        name = "עברית",
        tagColor = "#1E5EFF",
        tagStyle = USENET_BADGE_STYLE_LABEL,
        textColor = "#FFFFFF",
    )
    private val BADGE_EN = BADGE_HE.copy(name = "Hebrew")
    private val BADGE get() = if (ShontiLang.isHebrew) BADGE_HE else BADGE_EN

    // A plain "עברית" on a file that only has Hebrew subtitles was read as "dubbed": the badge now says which it is.
    private val DUBBED = Regex("""מדובב|דיבוב""")
    private val SUBS = Regex("""(?i)(heb[\s._-]?subs?|מתורגם|תרגום|כתוביות)""")
    private val DUBBED_BADGE get() = BADGE_HE.copy(name = heEn("מדובב", "Hebrew dub"))
    private val SUBS_BADGE get() = BADGE_HE.copy(name = heEn("כתוביות בעברית", "Hebrew subs"))

    private fun textOf(stream: StreamItem): String =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints.filename).joinToString(" ")

    fun hasHebrew(stream: StreamItem): Boolean {
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints.filename)
            .joinToString(" ")
        return HEBREW.containsMatchIn(text)
    }

    /** The badge to add in front of the stream's own label badges, or nothing. */
    fun extra(stream: StreamItem): List<StreamBadge> =
        if (stream.badges.none { it.name == BADGE.name } && hasHebrew(stream)) {
            val text = textOf(stream)
            listOf(
                when {
                    DUBBED.containsMatchIn(text) -> DUBBED_BADGE
                    SUBS.containsMatchIn(text) -> SUBS_BADGE
                    else -> BADGE
                },
            )
        } else {
            emptyList()
        }
}
