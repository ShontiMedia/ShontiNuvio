package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge

/**
 * ShontiNuvio: a built-in "עברית" badge on sources whose release carries Hebrew subtitles or dubbing
 * (HebSub, Hebrew, מתורגם, מדובב...), shown even without an imported badge pack.
 */
object ShontiHebrewBadge {
    private val HEBREW = Regex(
        """(?i)(heb[\s._-]?subs?|\bhebrew\b|\bheb\b|מתורגם|תרגום|כתוביות|מדובב|דיבוב|עברית|🇮🇱)"""
    )
    private val BADGE = StreamBadge(
        name = "עברית",
        tagColor = "#1E5EFF",
        tagStyle = "filled",
        textColor = "#FFFFFF",
    )

    fun hasHebrew(stream: Stream): Boolean {
        val text = listOfNotNull(
            stream.name, stream.title, stream.description, stream.behaviorHints?.filename,
        ).joinToString(" ")
        return HEBREW.containsMatchIn(text)
    }

    fun apply(stream: Stream): Stream {
        if (stream.badges.any { it.name == BADGE.name } || !hasHebrew(stream)) return stream
        return stream.copy(badges = listOf(BADGE) + stream.badges)
    }
}
