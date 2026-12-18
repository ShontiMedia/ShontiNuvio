package com.nuvio.tv.shonti

import android.content.Context
import com.nuvio.tv.domain.model.AddonStreams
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
    private val BADGE_HE = StreamBadge(
        name = "עברית",
        tagColor = "#1E5EFF",
        tagStyle = "filled",
        textColor = "#FFFFFF",
    )
    private val BADGE_EN = BADGE_HE.copy(name = "Hebrew")
    private val BADGE get() = if (ShontiLang.isHebrew) BADGE_HE else BADGE_EN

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

    // "Hebrew first" (idea from Nuvio Cha1m, 2026-12-08): inside each add-on's list, releases with Hebrew
    // subtitles or dubbing move to the top, keeping the add-on's own order otherwise. On by default
    // (off by default in the English install).
    private const val PREFS = "shonti_streams"
    private const val KEY_HEBREW_FIRST = "hebrew_first"

    fun isHebrewFirst(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HEBREW_FIRST, !ShontiEdition.isEnglish(context))

    fun setHebrewFirst(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HEBREW_FIRST, on).apply()
    }

    fun hebrewFirst(context: Context, groups: List<AddonStreams>): List<AddonStreams> {
        if (!isHebrewFirst(context)) return groups
        return groups.map { group ->
            val (hebrew, rest) = group.streams.partition(::hasHebrew)
            if (hebrew.isEmpty() || rest.isEmpty()) group else group.copy(streams = hebrew + rest)
        }
    }
}
