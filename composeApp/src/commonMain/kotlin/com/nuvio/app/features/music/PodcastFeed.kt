package com.nuvio.app.features.music

/** One episode of a show, as its feed lists it. It plays as a [MusicTrack] of its own kind ([isPodcast]). */
data class PodcastEpisode(val track: MusicTrack, val publishedMs: Long, val summary: String)

/**
 * Reads a podcast feed (RSS). By hand on purpose: the phone's shared code has no XML reader, a feed can be many
 * megabytes, and one cut off in the middle must still give the episodes before the cut.
 */
internal object PodcastFeed {
    /** Newest first. */
    fun parse(xml: String, show: PodcastShow): List<PodcastEpisode> {
        val episodes = mutableListOf<PodcastEpisode>()
        var at = xml.indexOf(ITEM)
        while (at >= 0 && episodes.size < MAX_EPISODES) {
            val end = xml.indexOf("</item>", at)
            if (end < 0) break
            // Not "<items>" or the like.
            if (isTagEnd(xml[at + ITEM.length])) episode(xml.substring(at, end), show)?.let { episodes += it }
            at = xml.indexOf(ITEM, end)
        }
        return episodes.distinctBy { it.track.id }.sortedByDescending { it.publishedMs }
    }

    private fun episode(item: String, show: PodcastShow): PodcastEpisode? {
        val url = attribute(item, "enclosure", "url")?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        return PodcastEpisode(
            track = MusicTrack(
                id = content(item, "guid")?.let(::plain)?.ifEmpty { null } ?: url,
                addonBase = PODCASTS,
                title = content(item, "title")?.let(::plain)?.ifEmpty { null } ?: show.title,
                artist = show.title,
                albumId = show.id,
                durationSec = content(item, "itunes:duration")?.let { durationSec(plain(it)) } ?: 0,
                artworkUrl = attribute(item, "itunes:image", "href") ?: show.artworkUrl,
                streamUrl = url,
            ),
            publishedMs = content(item, "pubDate")?.let { dateMs(plain(it)) } ?: 0,
            summary = (content(item, "description") ?: content(item, "itunes:summary"))?.let { plain(it.take(4_000)).take(300) }.orEmpty(),
        )
    }

    private fun isTagEnd(c: Char) = c == '>' || c == '/' || c.isWhitespace()

    /** Where `<name` begins, in [text]. */
    private fun tagAt(text: String, name: String): Int {
        var at = text.indexOf("<$name")
        while (at >= 0) {
            val after = text.getOrNull(at + name.length + 1) ?: return -1
            if (isTagEnd(after)) return at
            at = text.indexOf("<$name", at + 1)
        }
        return -1
    }

    private fun content(item: String, name: String): String? {
        val at = tagAt(item, name)
        if (at < 0) return null
        val open = item.indexOf('>', at)
        if (open < 0 || item[open - 1] == '/') return null
        val close = item.indexOf("</$name>", open)
        return if (close < 0) null else item.substring(open + 1, close)
    }

    private fun attribute(item: String, tag: String, name: String): String? {
        val at = tagAt(item, tag)
        if (at < 0) return null
        val end = item.indexOf('>', at).takeIf { it >= 0 } ?: return null
        val match = Regex("""\s$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(item.substring(at, end)) ?: return null
        return entities(match.groupValues[1].ifEmpty { match.groupValues[2] }).ifBlank { null }
    }

    /** Text without CDATA marks, tags and entities (HTML in a feed is often escaped, so entities come first too). */
    private fun plain(raw: String): String {
        val cdata = raw.contains("<![CDATA[")
        val text = if (cdata) raw.replace("<![CDATA[", "").replace("]]>", "") else entities(raw)
        return entities(text.replace(TAGS, " ")).replace(SPACES, " ").trim()
    }

    private fun entities(text: String): String = if ('&' !in text) text else text.replace(ENTITY) { match ->
        val name = match.groupValues[1]
        when {
            name.startsWith("#x", ignoreCase = true) -> character(name.drop(2).toIntOrNull(16))
            name.startsWith("#") -> character(name.drop(1).toIntOrNull())
            else -> NAMED[name]
        } ?: match.value
    }

    private fun character(code: Int?): String? = when (code) {
        null -> null
        in 1..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> (code - 0x10000).let { charArrayOf((0xD800 + (it shr 10)).toChar(), (0xDC00 + (it and 0x3FF)).toChar()).concatToString() }
        else -> null
    }

    /** "1:02:03", "62:03" or "3723". */
    fun durationSec(text: String): Int {
        val parts = text.trim().split(':').map { it.trim().toDoubleOrNull() ?: return 0 }
        if (parts.size > 3) return 0
        return parts.fold(0.0) { sum, part -> sum * 60 + part }.toInt().coerceAtLeast(0)
    }

    /** "Wed, 30 Dec 2026 03:00:00 +0200" as milliseconds since 1970; 0: not a date. */
    fun dateMs(text: String): Long {
        val m = DATE.find(text) ?: return 0
        val (day, monthName, year, hour, minute, second, zone) = m.destructured
        val month = MONTHS.indexOf(monthName.lowercase()).takeIf { it >= 0 } ?: return 0
        val seconds = daysSince1970(year.toInt(), month + 1, day.toInt()) * 86_400 +
            hour.toInt() * 3_600 + minute.toInt() * 60 + (second.toIntOrNull() ?: 0) - zoneSec(zone)
        return seconds * 1_000
    }

    private fun zoneSec(zone: String): Int {
        val digits = zone.drop(1).replace(":", "").toIntOrNull()
        if (digits != null && zone[0] in "+-") return (digits / 100 * 3_600 + digits % 100 * 60) * if (zone[0] == '-') -1 else 1
        return when (zone.uppercase()) {
            "EST", "CDT" -> -5
            "EDT" -> -4
            "CST", "MDT" -> -6
            "MST", "PDT" -> -7
            "PST" -> -8
            else -> 0
        } * 3_600
    }

    private fun daysSince1970(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = y / 400
        val ofEra = y - era * 400
        val ofYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        return era * 146_097L + ofEra * 365 + ofEra / 4 - ofEra / 100 + ofYear - 719_468
    }

    /** "30.12.2026", by the clock of Greenwich: close enough for a day. Empty: unknown. */
    fun day(ms: Long): String {
        if (ms <= 0) return ""
        val z = ms / 86_400_000 + 719_468
        val era = z / 146_097
        val ofEra = z - era * 146_097
        val yearOfEra = (ofEra - ofEra / 1_460 + ofEra / 36_524 - ofEra / 146_096) / 365
        val ofYear = ofEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        val m = (5 * ofYear + 2) / 153
        val day = ofYear - (153 * m + 2) / 5 + 1
        val month = if (m < 10) m + 3 else m - 9
        return "$day.$month.${yearOfEra + era * 400 + if (month <= 2) 1 else 0}"
    }

    private const val ITEM = "<item"
    private const val MAX_EPISODES = 1_000
    private val TAGS = Regex("<[^>]*>")
    private val SPACES = Regex("""[\s\u00A0]+""")
    private val ENTITY = Regex("&(#?[A-Za-z0-9]{1,8});")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
    )
    private val DATE = Regex("""(\d{1,2})\s+([A-Za-z]{3})[a-z]*\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([+-]\d{2}:?\d{2}|[A-Za-z]*)""")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
}
