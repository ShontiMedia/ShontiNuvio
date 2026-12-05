package com.nuvio.tv.features.telegram

object TelegramSearchMatcher {

    private const val SEP = """[\s._\-x+,&:]{0,2}"""
    private const val SEP_MID = """[\s._\-x+,&:]{0,4}"""
    private val EPISODE_PATTERN = Regex(
        """[Ss][e]?(?:ason)?$SEP(\d{1,2})${SEP_MID}[Ee][p]?(?:isode)?$SEP(\d{1,4})""" +
        """|ע(?:ונה)?$SEP(\d{1,2})${SEP_MID}פ(?:רק)?$SEP(\d{1,4})""",
        RegexOption.IGNORE_CASE
    )
    private val EPISODE_ONLY_PATTERN = Regex("""פ(?:רק)?[\s._\-x+,&:]{0,2}(\d{1,4})""")
    private val YEAR_PATTERN = Regex("""\b(19|20)\d{2}\b""")
    private val NOISE = Regex("""[._\-\[\]()'",!?:]""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val SIZE_SUFFIX = Regex("""\.(mkv|mp4|avi|mov|wmv|m4v|ts|m2ts)$""", RegexOption.IGNORE_CASE)
    private val HEBREW_RANGE = 0x0590..0x05FF
    private val GAP_OK = Regex("""(19|20)\d{2}|\d{3,4}p|עונה|season|ה?סדרה|series|\d{1,2}""", RegexOption.IGNORE_CASE)
    private val SEQUEL_TAIL = Regex(""" (\d|ii|iii|iv)$""")
    private const val SEQUEL_AFTER = """ (?:part |חלק )?(?:[2-9]|ii|iii|iv|v)(?: |$)"""
    val HEBREW_TAGS = Regex("""מתורגם|תרגום|כתוביות|מדובב|דיבוב|hebsub|heb\.?sub|hebdub|heb[ ._-]dub|hebrew""", RegexOption.IGNORE_CASE)

    /**
     * Hebrew-dubbed files ("מדובב", "דיבוב", "HebDub", "Heb.Dub"): always kept and listed first.
     * A bare English "Dubbed" is left out: "Hindi Dubbed" and the like are other languages.
     */
    val DUB_TAGS = Regex("""מדובב|דיבוב|hebdub|heb[ ._-]?dub|hebrew[ ._-]?dub""", RegexOption.IGNORE_CASE)

    /** "Dubbed into Japanese/English" and the plural "מדובבים" (a channel blurb) are not a Hebrew dub. */
    private val DUB_NOT_HEBREW = Regex("""מדובבים|דיבוב (?:יפני|אנגלי|רוסי|ערבי)|מדובב ל(?:יפנית|אנגלית|רוסית|ערבית|ספרדית)""")

    /** Subtitle kinds, checked in this order: machine-translated, burned-in Hebrew, no subtitles. */
    private val MACHINE_TRANSLATED = Regex("""(?:^|[^א-ת])ת(?:רגום)?[._ ](?:מכונה|גוגל)""")
    private val BURNED_IN = Regex("""(?:^|[^א-ת])ת(?:רגום)?(?:[._ ]עברית)?[._ ](?:מובנה|מוצמד)|מתורגם|hebsub|heb[._ -]sub""", RegexOption.IGNORE_CASE)
    private val NOT_SUBBED = Regex("""(?:ללא|בלי)[._ ]תרגום""")

    fun isDubbed(fileName: String, caption: String): Boolean =
        DUB_TAGS.containsMatchIn("$fileName $caption".replace(DUB_NOT_HEBREW, " "))

    /** A Hebrew tag that really means Hebrew: "ללא תרגום" (no subtitles) contains the word "תרגום" but is not one. */
    fun hasHebrewTag(fileName: String, caption: String): Boolean =
        HEBREW_TAGS.containsMatchIn("$fileName $caption".replace(NOT_SUBBED, " ").replace(DUB_NOT_HEBREW, " "))

    /** Hebrew release for the sort: a Hebrew tag, or any Hebrew letter in the name/caption (but not "no subtitles"). */
    fun isHebrewRelease(fileName: String, caption: String): Boolean =
        isDubbed(fileName, caption) || hasHebrewTag(fileName, caption) ||
            (isHebrew("$fileName $caption") && !NOT_SUBBED.containsMatchIn("$fileName $caption"))

    /** The language part of the stream line: dub, then one subtitle kind. */
    fun languageLabel(fileName: String, caption: String): String {
        val text = "$fileName $caption"
        val dubbed = isDubbed(fileName, caption)
        val subs = when {
            MACHINE_TRANSLATED.containsMatchIn(text) -> "🤖 תרגום מכונה"
            BURNED_IN.containsMatchIn(text) -> "תרגום מובנה"
            NOT_SUBBED.containsMatchIn(text) -> "ללא תרגום מובנה"
            !dubbed && hasHebrewTag(fileName, caption) -> "עברית"
            else -> ""
        }
        return listOfNotNull("🗣️ מדובב".takeIf { dubbed }, subs.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    // ---- Quality: the file name first, the caption only when the name says nothing ----
    private val QUALITY_KEYS = listOf(
        "SCR" to listOf("dvdscr", "screener", ".scr.", ".r5.", ".r6."),
        "CAM" to listOf(
            "1xbet", "betwin", ".cam.", "camrip", "cam.rip", "dvdcam", "dvd.cam", "dvdts", "hdcam", ".hd.cam",
            ".hctc", ".hc.tc", ".hdtc", ".hd.tc", "hdts", ".hd.ts", "hqcam", ".tc.", ".tc1", ".tc7",
            ".ts.", ".ts1", ".ts7", "tsrip", "telecine", "telesync", "tele.sync"
        ),
        "1080p" to listOf(".fhd."),
        "4K" to listOf(".4k.", "ultrahd", "ultra.hd", ".uhd.", "uhdtv", "uhd.tv"),
    )

    /** Same order as before (low first): "o" for a zero is a common typo in file names. */
    private val RESOLUTIONS = listOf(
        "360p" to "360|36o",
        "240p" to "240|24o",
        "480p" to "480|48o",
        "720p" to "720|72o",
        "1080p" to "1080|1o8o|108o|1o80",
        "4K" to "2160|216o",
    )
    private val BARE_RESOLUTIONS = listOf("4K" to "2160", "1080p" to "1080", "720p" to "720")

    /** Sort order, best first. "HD" = no resolution written anywhere. */
    private val QUALITY_ORDER = listOf("4K", "1080p", "720p", "480p", "HD", "SCR", "CAM", "360p", "240p")

    fun quality(fileName: String, caption: String): String = qualityOf(fileName) ?: qualityOf(caption) ?: "HD"

    fun qualityRank(quality: String): Int = QUALITY_ORDER.indexOf(quality).let { if (it < 0) QUALITY_ORDER.size else it }

    private fun qualityOf(raw: String): String? {
        if (raw.isBlank()) return null
        // dots around the text so ".ts." / ".4k." also match at the very start or end
        val t = "." + raw.lowercase().replace(' ', '.').replace('_', '.').replace('-', '.').replace(SIZE_SUFFIX, "") + "."
        QUALITY_KEYS.take(2).forEach { (label, keys) -> if (keys.any { it in t }) return label }
        // A resolution counts with its "p"/"i" ("1080p"), or as the height of "1920x1080". A bare number is
        // usually an episode ("One Piece 1080", "Naruto 480") or a size ("720MB").
        RESOLUTIONS.forEach { (label, digits) -> if (Regex("(?<![0-9a-z])(?:[0-9o]{3,4}x)?(?:$digits)[pi](?![0-9a-z])").containsMatchIn(t)) return label }
        RESOLUTIONS.forEach { (label, digits) -> if (Regex("(?<![0-9a-z])[0-9o]{3,4}x(?:$digits)(?![0-9a-z])").containsMatchIn(t)) return label }
        QUALITY_KEYS.drop(2).forEach { (label, keys) -> if (keys.any { it in t }) return label }
        // Bare and on its own, only the sizes that are rarely an episode number.
        BARE_RESOLUTIONS.forEach { (label, token) -> if (".$token." in t) return label }
        return if (".hd." in t) "720p" else null
    }

    fun score(
        fileName: String,
        caption: String,
        title: String,
        localizedTitle: String? = null,
        englishTitle: String? = null,
        year: Int?,
        season: Int?,
        episode: Int?
    ): Int {
        val combined = "$fileName $caption"
        val normalizedCombined = normalize(combined)
        val normalizedTitle = normalize(title)
        val normalizedLocalized = localizedTitle?.let { normalize(it) }
        val normalizedEnglish = englishTitle?.let { normalize(it) }

        // Whole words only: "Up" must not match "update", "It" must not match "italy".
        val padded = " $normalizedCombined "
        fun hasWords(t: String?) = !t.isNullOrBlank() && padded.contains(" $t ")
        val engMatch = hasWords(normalizedEnglish)
        val locMatch = hasWords(normalizedLocalized)
        val appMatch = hasWords(normalizedTitle)

        if (!engMatch && !locMatch && !appMatch) return 0

        // The title must be the show's whole name, not part of another one:
        // "הבריחה מדנמורה ע1פ2" or "הרלן קובן: הבריחה ע1פ2" are other shows when "הבריחה" is asked for.
        val matchedTitles = listOfNotNull(
            normalizedEnglish?.takeIf { engMatch }, normalizedLocalized?.takeIf { locMatch }, normalizedTitle.takeIf { appMatch }
        ).distinct()
        val rawSpaced = combined.replace('_', ' ').replace('.', ' ').lowercase()
        val standsAlone = matchedTitles.any { t ->
            val partOfLonger = Regex(":\\s*" + Regex.escape(t) + "(\\s|$)").containsMatchIn(rawSpaced)
            val wordsBetween = season != null && extraWordsBeforeEpisode(padded, t)
            !partOfLonger && !wordsBetween
        }
        if (!standsAlone) return 0

        var score = 60

        // Sequel guard: "Avatar 2" / "Frozen II" when "Avatar" / "Frozen" was asked for.
        if (season == null) {
            val matched = listOfNotNull(
                normalizedEnglish?.takeIf { engMatch }, normalizedLocalized?.takeIf { locMatch }, normalizedTitle.takeIf { appMatch }
            )
            val sequel = matched.any { t ->
                !SEQUEL_TAIL.containsMatchIn(" $t") &&
                    Regex(" " + Regex.escape(t) + SEQUEL_AFTER).containsMatchIn(padded)
            }
            if (sequel) score -= 25
        }

        if (year != null) {
            val fileYears = YEAR_PATTERN.findAll(combined).map { it.value.toInt() }.toList()
            score += when {
                fileYears.contains(year) -> 20
                fileYears.any { kotlin.math.abs(it - year) == 1 } -> 5
                fileYears.isEmpty() -> 5
                else -> -10
            }
        }

        if (season != null && episode != null) {
            val seFile = extractSeasonEpisode(fileName)
            val seCaption = extractSeasonEpisode(caption)
            val rightSE = (seFile?.first == season && seFile.second == episode) ||
                    (seCaption?.first == season && seCaption.second == episode)
            when {
                rightSE -> score += 20
                seFile != null || seCaption != null -> return 0
                season == 1 -> {
                    val epFile = extractEpisodeOnly(fileName)
                    val epCaption = extractEpisodeOnly(caption)
                    when {
                        epFile == episode || epCaption == episode -> score += 20
                        epFile != null || epCaption != null -> return 0
                        else -> score -= 10
                    }
                }
                else -> score -= 10
            }
        } else if (season == null) {
            if (EPISODE_PATTERN.containsMatchIn(combined) || EPISODE_PATTERN.containsMatchIn(normalizedCombined)) {
                score -= 20
            }
        }

        return score.coerceIn(0, 100)
    }

    /** True when other title words sit between the show name and its season/episode tag. */
    private fun extraWordsBeforeEpisode(padded: String, title: String): Boolean {
        val start = padded.indexOf(" $title ")
        if (start < 0) return false
        val tail = padded.substring(start + title.length + 2)
        val m = EPISODE_PATTERN.find(tail) ?: EPISODE_ONLY_PATTERN.find(tail) ?: return false
        val gap = tail.substring(0, m.range.first).trim()
        if (gap.isEmpty()) return false
        return gap.split(' ').any { w -> w.isNotBlank() && !GAP_OK.matches(w) }
    }

    private fun extractSeasonEpisode(text: String): Pair<Int, Int>? {
        val m = EPISODE_PATTERN.find(text) ?: EPISODE_PATTERN.find(normalize(text)) ?: return null
        val s = m.groupValues[1].toIntOrNull() ?: m.groupValues[3].toIntOrNull() ?: return null
        val e = m.groupValues[2].toIntOrNull() ?: m.groupValues[4].toIntOrNull() ?: return null
        return s to e
    }

    private fun extractEpisodeOnly(text: String): Int? {
        val m = EPISODE_ONLY_PATTERN.find(text) ?: EPISODE_ONLY_PATTERN.find(normalize(text)) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    fun buildMovieQueries(title: String, year: Int?, localizedTitle: String? = null, englishTitle: String? = null): List<String> {
        val primary = englishTitle?.let { cleanTitle(it) } ?: cleanTitle(title)
        val localized = localizedTitle?.let { cleanTitle(it) }
        val queries = mutableListOf<String>()
        if (year != null) queries.add("$primary $year")
        queries.add(primary)
        if (localized != null && !localized.equals(primary, ignoreCase = true)) {
            if (year != null) queries.add("$localized $year")
            queries.add(localized)
        }
        return queries.distinct()
    }

    fun buildSeriesQueries(
        title: String,
        season: Int,
        episode: Int,
        localizedTitle: String? = null,
        englishTitle: String? = null
    ): List<String> {
        val engBase = englishTitle?.let { cleanTitle(it) } ?: cleanTitle(title)
        val locBase = localizedTitle?.let { cleanTitle(it) }
        val titlesAreSame = locBase == null || locBase.equals(engBase, ignoreCase = true)
        val s = season.toString()
        val e = episode.toString()
        val s2 = season.toString().padStart(2, '0')
        val e2 = episode.toString().padStart(2, '0')

        val queries = mutableListOf<String>()

        // Always search by title alone as a broad fallback. Telegram search is
        // token based, so requiring SxxEyy in the Telegram query can miss files
        // whose filename uses a different episode notation. The matcher below
        // still enforces the requested season/episode before returning streams.
        queries += engBase
        if (!titlesAreSame && locBase != null) queries += locBase

        // Hebrew notation (ע1 פ5 / עונה 1 פרק 5) with the Hebrew name; a show with one name only
        // (an Israeli show known by its Hebrew name, or a show with no Hebrew name) gets it too,
        // since Hebrew uploaders write "<name> ע1 פ5" either way.
        val hebTitle = locBase?.takeIf { isHebrew(it) } ?: engBase
        queries += listOf(
            "$hebTitle ע$s פ$e",
            "$hebTitle ע${s}פ${e}",
            "$hebTitle עונה $s פרק $e",
        )
        if (season == 1) queries += listOf("$hebTitle פ$e", "$hebTitle פרק $e")

        if (!titlesAreSame && locBase != null) {
            queries += listOf(
                "$locBase s${s}e${e}",
                "$locBase s${s2}e${e2}",
                "$locBase s$s e$e",
                "$locBase s$s2 e$e2",
            )
        }

        queries += listOf(
            "$engBase s${s}e${e}",
            "$engBase s${s2}e${e2}",
            "$engBase s$s e$e",
            "$engBase s$s2 e$e2",
        )

        return queries.map { it.lowercase() }.distinct()
    }

    fun isHebrew(s: String) = s.any { it.code in HEBREW_RANGE }

    private fun cleanTitle(title: String): String {
        val stripped = foldAccents(title).replace(":", "").replace("  ", " ").trim()
        return stripped
    }

    private const val ACCENTED = "àáâãäåāăąçćčďđèéêëēėęěğìíîïīįıłñńňòóôõöøōőřśšşťùúûüūůűųýÿžźż"
    private const val PLAIN = "aaaaaaaaacccddeeeeeeeegiiiiiiilnnnoooooooorssstuuuuuuuuyyzzz"

    /** Shôgun -> Shogun, México -> Mexico: release names are written without accents. */
    fun foldAccents(text: String): String = buildString(text.length) {
        text.forEach { c ->
            val i = ACCENTED.indexOf(c.lowercaseChar())
            append(if (i < 0) c else if (c.isUpperCase()) PLAIN[i].uppercaseChar() else PLAIN[i])
        }
    }

    private fun normalize(text: String): String =
        foldAccents(text).replace(SIZE_SUFFIX, "")
            .replace(NOISE, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .lowercase()
}
