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
        if (hasHebrewAudio(stream)) return true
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

    // Dubbed into Hebrew, by its name: מדובב, HebDub, Hebrew.Dub (not "מדובבים לרוסית" and the like).
    private val DUBBED = Regex("""(?i)(מדובב|דיבוב|hebdub|heb[\s._-]?dub|hebrew[\s._-]?dub)""")
    private val DUB_NOT_HEBREW = Regex("""מדובבים|דיבוב (?:יפני|אנגלי|רוסי|ערבי)|מדובב ל(?:יפנית|אנגלית|רוסית|ערבית|ספרדית)""")
    // Usenet releases follow scene naming, where a language tag names the audio: Movie.2026.HEBREW.1080p
    // is Hebrew audio. Hebrew subtitles are tagged HebSub / Hebrew.Subs, which this leaves out.
    private val SCENE_HEBREW_AUDIO = Regex("""(?i)(?<![\p{L}\p{N}])hebrew(?![\p{L}\p{N}])(?![\s._-]*sub)""")

    // Our debrid formatter lists a file's languages as "🗣️ 🇬🇧,🇮🇱". The list can come from the release name, so a
    // release tagged HebSub is left out.
    private val HEBREW_AUDIO_LINE = Regex("""🗣[^\n]*🇮🇱""")
    private val HEBREW_SUBS = Regex("""(?i)(?:hebsub|heb[\s._-]+sub|hebrew[\s._-]*sub)""")

    /** Whether [stream] is a Hebrew-dubbed release (Usenet: also a scene HEBREW tag). */
    fun isDubbed(stream: Stream): Boolean {
        val text = listOfNotNull(
            stream.name, stream.title, stream.description, stream.behaviorHints?.filename,
        ).joinToString(" ").replace(DUB_NOT_HEBREW, " ")
        return hasHebrewAudio(stream) || DUBBED.containsMatchIn(text) ||
            (HEBREW_AUDIO_LINE.containsMatchIn(text) && !HEBREW_SUBS.containsMatchIn(text)) ||
            (stream.isUsenet() && SCENE_HEBREW_AUDIO.containsMatchIn(text))
    }

    // Idea from Edge14's HebDub v2 (2026-12-18): the Usenet indexer itself reports a Hebrew audio track
    // (Newznab language attr), which also catches MULTI releases whose name doesn't say HEBREW.
    private fun hasHebrewAudio(stream: Stream): Boolean =
        stream.usenetAudioLanguages.any { it.equals("he", ignoreCase = true) || it.startsWith("he-", ignoreCase = true) }

    fun hebrewFirst(context: Context, groups: List<AddonStreams>): List<AddonStreams> {
        if (!isHebrewFirst(context)) return groups
        return groups.map { group ->
            // ShontiNuvio (owner 2026-12-18): Hebrew-dubbed first, then other Hebrew (subtitles), then the rest.
            val (dubbed, notDubbed) = group.streams.partition(::isDubbed)
            val (hebrew, rest) = notDubbed.partition(::hasHebrew)
            val ordered = dubbed + hebrew + rest
            if (ordered == group.streams) group else group.copy(streams = ordered)
        }
    }
}
