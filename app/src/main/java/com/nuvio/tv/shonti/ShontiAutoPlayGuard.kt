package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.Stream

/**
 * Automatic play only (owner 2026-12-26): what it should not take just because it is first in the list.
 * The order of the list never changes, and a source picked by hand is never touched.
 *  - [isPoorCopy]: filmed in a cinema (CAM / TS / TC / screener), or a sample file. Taken when there is nothing better.
 *  - [isNotice]: an add-on's message shown as a source ("not configured", "please donate"). Taken last of all.
 * The notice rule follows Nuviofy's (jyan1992/nuviofy, GPL-3.0): anything that looks like a video is never a notice.
 */
object ShontiAutoPlayGuard {
    private val CAM_STRONG = Regex(
        """(?i)(?<![a-z0-9])(hd-?cam(rip)?|cam-?rip|hd-?ts(rip)?|ts-?rip|telesync|hd-?tc|telecine|(dvd|bd|web)-?scr|screener|pre-?dvd(rip)?)(?![a-z0-9])"""
    )
    // "CAM", "TS", "TC" and "SCR" are also ordinary letters (the film "Cam", a .ts file): they count only
    // after a year or a resolution, or alone on their line.
    private val CAM_AFTER_YEAR = Regex(
        """(?i)(?<![a-z0-9])((19|20)\d\d|\d{3,4}p)(?![a-z0-9]).*(?<![a-z0-9])(cam|ts|tc|scr)(?![a-z0-9])"""
    )
    private val CAM_ALONE = Regex("""(?i)^[^\p{L}\p{N}]*(cam|ts|tc|scr)[^\p{L}\p{N}]*$""")
    private val PROPER_SOURCE = Regex(
        """(?i)(remux|blu-?ray|\bb[dr]-?rip\b|web[\s._-]?(dl|rip)|\bhdtv\b|\bdvd-?rip\b)"""
    )
    // Lower case only: a release may really end in "TS".
    private val TS_EXTENSION = Regex("""\.m?ts(?=\s|$|[?"')\]])""")
    private val SAMPLE = Regex(
        """(?i)(^|[\s/\\._\[(-])sample[\])]?\.(mkv|mp4|avi|m2ts|ts|mov|wmv|m4v)$|^sample[._-].*\.(mkv|mp4|avi|m2ts|ts|mov|wmv|m4v)$"""
    )

    private val VIDEO_WORDS = Regex(
        """(?i)(\d{3,4}[pi]\b|\b4k\b|\buhd\b|\bhdr|dolby|hevc|\b[xh][\s.]?26[45]\b|\bav1\b|remux|blu-?ray|web-?(dl|rip)|hdtv|bdrip|dvdrip|atmos|\bddp|\bdts\b|\baac\b|\bac-?3\b|\.(mkv|mp4|avi|m3u8|ts)\b|\d\s*[gm]i?b\b)"""
    )
    private val NOTICE = Regex(
        """(?i)(support (the|this|our) (project|add-?on|development|developer)|\bsupport us\b|\bdonat(e|ion|ions)\b|patreon|ko-?fi\b|buy me a coffee""" +
            """|\b(join|visit) (the|our|us on|my) ?(discord|telegram)|discord\.gg|currently unavailable|temporarily unavailable""" +
            """|\bno (streams|sources|results|links)( were)? (available|found)|please (re-?)?(configure|install)|(re-?)?configure (the|this|your) add-?on""" +
            """|not configured|(link|token|subscription|trial|account)( has| is)? expired|(invalid|missing|wrong) (api ?|debrid )?(key|token|config)""" +
            """|api key (is )?(invalid|missing|required)|לא נמצאו (מקורות|תוצאות)|המפתח (לא תקין|פג))"""
    )
    private val NOTICE_LINE = Regex("""(?i)^[^\p{L}\p{N}]*(error|warning|notice|expired|unavailable|not available)\s*([:!.-]|$)""")

    private fun lines(stream: Stream): List<String> =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename)
            .flatMap { it.lines() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** A cinema recording, a screener or a sample file. */
    fun isPoorCopy(stream: Stream): Boolean {
        val lines = lines(stream)
        if (lines.any(SAMPLE::containsMatchIn)) return true
        if (lines.any(PROPER_SOURCE::containsMatchIn)) return false
        return lines.any { line ->
            val text = line.replace(TS_EXTENSION, "")
            CAM_STRONG.containsMatchIn(text) || CAM_AFTER_YEAR.containsMatchIn(text) || CAM_ALONE.matches(text)
        }
    }

    /** A message of the add-on and not a video. */
    fun isNotice(stream: Stream): Boolean {
        if (stream.infoHash != null || stream.ytId != null || stream.serverTarget != null) return false
        if (stream.isUsenet() || stream.isDirectDebrid()) return false
        if ((stream.behaviorHints?.videoSize ?: 0L) > 0L) return false
        val lines = lines(stream)
        if (lines.any(VIDEO_WORDS::containsMatchIn)) return false
        return lines.any { NOTICE.containsMatchIn(it) || NOTICE_LINE.containsMatchIn(it) }
    }
}
