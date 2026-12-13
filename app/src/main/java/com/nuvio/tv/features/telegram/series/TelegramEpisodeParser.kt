package com.nuvio.tv.features.telegram.series

import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: reads season / episode / part from a channel post's file name and caption, and sorts a channel's
 * files into seasons and episodes the way the channel numbers them (not TMDB's numbering).
 */
object TelegramEpisodeParser {
    data class Parsed(val season: Int?, val episode: Int?, val part: Int?)

    private const val SEP = """[\s._\-x+,&:]{0,2}"""
    private const val SEP_MID = """[\s._\-x+,&:]{0,4}"""

    private val SEASON_EPISODE = Regex(
        """(?<![a-z])s(?:eason)?$SEP(\d{1,2})${SEP_MID}e(?:p(?:isode)?)?$SEP(\d{1,4})(?!\d)""" +
            """|ע(?:ונה)?$SEP(\d{1,2})${SEP_MID}פ(?:רק)?$SEP(\d{1,4})(?!\d)""",
        RegexOption.IGNORE_CASE
    )
    private val CROSS = Regex("""(?<![\dx])(\d{1,2})x(\d{2,3})(?![\dp])""", RegexOption.IGNORE_CASE)
    private val SEASON_ONLY = Regex(
        """עונה[\s._\-:]{0,3}(\d{1,2})(?!\d)|(?<![a-z])season[\s._\-:]{0,3}(\d{1,2})(?!\d)|(?<![a-z\d])s(\d{1,2})(?![\de])""",
        RegexOption.IGNORE_CASE
    )
    private val EPISODE_ONLY = Regex(
        """פרק[\s._\-:#]{0,3}(\d{1,4})(?!\d)|(?<![א-ת])פ(\d{1,4})(?!\d)|(?<![a-z])(?:episode|ep|e|b[öo]l[üu]m)[\s._\-:#]{0,3}(\d{1,4})(?![\dp])""",
        RegexOption.IGNORE_CASE
    )
    private val PART = Regex("""(?:חלק|part|pt)[\s._\-:#]{0,3}(\d{1,2})(?!\d)""", RegexOption.IGNORE_CASE)
    private val EXTENSION = Regex("""\.(mkv|mp4|avi|mov|wmv|m4v|ts|m2ts|webm)$""", RegexOption.IGNORE_CASE)
    private val NOISE_NUMBERS = Regex(
        """(?<!\d)(?:19|20)\d{2}(?!\d)|\d{3,4}p|[xh]\.?26[45]|\d+(?:\.\d+)?\s?(?:gb|mb)|\d{3,4}x\d{3,4}|5\.1|7\.1|2\.0|aac\d?""",
        RegexOption.IGNORE_CASE
    )
    private val LONE_NUMBER = Regex("""(?<![\d.])(\d{1,3})(?![\d.])""")

    fun parse(fileName: String, caption: String): Parsed {
        val name = fileName.replace(EXTENSION, "")
        val sources = listOf(name, caption).filter { it.isNotBlank() }
        val part = sources.firstNotNullOfOrNull { PART.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        for (text in sources) {
            SEASON_EPISODE.find(text)?.let { m ->
                val s = m.groupValues[1].toIntOrNull() ?: m.groupValues[3].toIntOrNull()
                val e = m.groupValues[2].toIntOrNull() ?: m.groupValues[4].toIntOrNull()
                if (s != null && e != null) return Parsed(s, e, part)
            }
            CROSS.find(text)?.let { m ->
                val s = m.groupValues[1].toInt()
                val e = m.groupValues[2].toInt()
                if (s in 1..40) return Parsed(s, e, part)
            }
        }
        val season = sources.firstNotNullOfOrNull { text ->
            SEASON_ONLY.find(text)?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
        }
        val episode = sources.firstNotNullOfOrNull { text ->
            EPISODE_ONLY.find(text.replace(PART, " "))?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
        } ?: loneNumber(name)
        return Parsed(season, episode, part)
    }

    /** "Show Name 07 720p" / "Show - 12": the only plain number left once years, quality and sizes are gone. */
    private fun loneNumber(name: String): Int? {
        val cleaned = name.replace(NOISE_NUMBERS, " ").replace(PART, " ").replace(SEASON_ONLY, " ")
        val numbers = LONE_NUMBER.findAll(cleaned).map { it.groupValues[1].toInt() }.filter { it in 1..999 }.toList()
        return numbers.singleOrNull()
    }

    fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("""[֑-ׇ]"""), "")
            .replace(Regex("""[._\-\[\]()'"״׳,!?:|/\\]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /** True when a post names one of [keywords] (whole words, Hebrew or English, case and punctuation ignored). */
    fun matchesKeywords(fileName: String, caption: String, keywords: List<String>): Boolean {
        if (keywords.isEmpty()) return true
        val text = " ${normalize("$fileName $caption")} "
        return keywords.map(::normalize).filter { it.isNotEmpty() }.any { keyword ->
            text.contains(" $keyword ") || text.contains(" ה$keyword ") || text.contains(" ו$keyword ")
        }
    }

    /**
     * Sorts files into episodes. Files with the same season/episode/part are versions of one episode.
     * Split episodes (part 1 / part 2) become their own episodes and that season is renumbered in order.
     * Files with no number at all follow the numbered ones, by upload date.
     */
    fun episodes(files: List<TelegramEpisodeFile>): List<TelegramEpisode> {
        if (files.isEmpty()) return emptyList()
        val bySeason = files.groupBy { it.season ?: 1 }
        val result = mutableListOf<TelegramEpisode>()
        for ((season, seasonFiles) in bySeason.toSortedMap()) {
            val numbered = seasonFiles.filter { it.episode != null }
            val unnumbered = seasonFiles.filter { it.episode == null }.sortedBy { it.date }
            val groups = numbered
                .groupBy { (it.episode ?: 0) to (it.part ?: 0) }
                .toSortedMap(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
            val hasParts = numbered.any { it.part != null }
            var next = 1
            for ((key, group) in groups) {
                val number = if (hasParts) next else key.first
                val label = if (key.second > 0) heEn("פרק ${key.first} (חלק ${key.second})", "Episode ${key.first} (part ${key.second})") else heEn("פרק ${key.first}", "Episode ${key.first}")
                result += TelegramEpisode(season, number, label, group.sortedByDescending { it.sizeBytes })
                next = number + 1
            }
            var extra = (result.filter { it.season == season }.maxOfOrNull { it.episode } ?: 0) + 1
            for (file in unnumbered) {
                result += TelegramEpisode(season, extra, file.caption.lineSequence().firstOrNull()?.trim()?.take(80)
                    ?.ifBlank { null } ?: heEn("פרק $extra", "Episode $extra"), listOf(file))
                extra++
            }
        }
        return result
    }
}
