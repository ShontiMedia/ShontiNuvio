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
    private val NIQQUD = Regex("[\u0591-\u05C7]")
    /** "Grey's" = "Greys", "ג'יין" = "גיין", "צה״ל" = "צהל": release names drop these marks. */
    private val APOSTROPHES = Regex("['’‘`׳״]")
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
    private val NOT_SUBBED_PHRASE = Regex("""(?:ללא|בלי)[._ ]תרגום(?:[._ ](?:מובנה|מוצמד))?""")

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
            // The file name wins over the post text, and "ללא תרגום מובנה" contains "תרגום מובנה" (2026-12-18).
            NOT_SUBBED.containsMatchIn(fileName) -> "ללא תרגום מובנה"
            BURNED_IN.containsMatchIn(text.replace(NOT_SUBBED_PHRASE, " ")) -> "תרגום מובנה"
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
        val caption = captionHeading(caption)
        val combined = "$fileName $caption"
        val normalizedCombined = normalize(combined)
        val normalizedTitle = normalize(title)
        val normalizedLocalized = localizedTitle?.let { normalize(it) }
        val normalizedEnglish = englishTitle?.let { normalize(it) }

        // Whole words only: "Up" must not match "update", "It" must not match "italy".
        val padded = " $normalizedCombined "
        // Movies also match with a part number inserted: "Mission Impossible 7 Dead Reckoning".
        fun hasWords(t: String?) = !t.isNullOrBlank() &&
            (padded.contains(" $t ") || (season == null && matchesWithInsertedPart(padded, t)))
        val engMatch = hasWords(normalizedEnglish)
        val locMatch = hasWords(normalizedLocalized)
        val appMatch = hasWords(normalizedTitle)

        if (!engMatch && !locMatch && !appMatch) return 0

        // The title must be the show's whole name, not part of another one:
        // "הבריחה מדנמורה ע1פ2" or "הרלן קובן: הבריחה ע1פ2" are other shows when "הבריחה" is asked for.
        val matchedTitles = listOfNotNull(
            normalizedEnglish?.takeIf { engMatch }, normalizedLocalized?.takeIf { locMatch }, normalizedTitle.takeIf { appMatch }
        ).distinct()
        val rawSpaced = combined.replace(NIQQUD, "").replace(APOSTROPHES, "").replace('_', ' ').replace('.', ' ').lowercase()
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

    /** "mission impossible 7 dead reckoning" for "mission impossible dead reckoning": one 1-99 number between two title words, nothing dropped. */
    internal fun matchesWithInsertedPart(padded: String, title: String): Boolean {
        val words = title.split(' ').filter { it.isNotBlank() }
        for (split in 2..words.size - 2) {
            if (words[split - 1].none { it.isLetter() } || words[split].none { it.isLetter() }) continue
            val before = words.subList(0, split).joinToString(" ") { Regex.escape(it) }
            val after = words.subList(split, words.size).joinToString(" ") { Regex.escape(it) }
            if (Regex(" $before [1-9][0-9]? $after ").containsMatchIn(padded)) return true
        }
        return false
    }

    /**
     * The caption's heading only: its first two lines, plus the line with the episode tag and the one above it.
     * A plot summary below the heading can name other shows or episodes and must not decide the match.
     */
    fun captionHeading(caption: String): String {
        val lines = caption.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 2) return lines.joinToString("\n")
        val marker = lines.indexOfFirst { line ->
            EPISODE_PATTERN.containsMatchIn(line) || EPISODE_PATTERN.containsMatchIn(normalize(line)) || EPISODE_ONLY_PATTERN.containsMatchIn(line)
        }
        val keep = sortedSetOf(0, 1)
        if (marker > 1) { keep.add(marker - 1); keep.add(marker) }
        return keep.joinToString("\n") { lines[it] }
    }

    private val CHANNEL_EXTRA_WORD = Regex(
        """(?:ה?עונ(?:ה|ות)|season|seasons|s\d{1,2}|\d{1,4}|(?:19|20)\d{2}|\d{3,4}p|hd|fhd|uhd|4k|ו?כל|ה?פרקים|פרקים|ה?סדרה|series|tv|full|episodes|""" +
            """מתורגם|מתורגמ(?:ת|ים|ות)|תרגום|כתוביות|מדובב(?:ת|ים|ות)?|דיבוב|עברית|ב?עברית|hebsub|hebdub|hebrew|ערוץ|ה?רשמי|official|ישיר|לצפייה|צפייה|ישירה|""" +
            """ו?סרטים|ו?סדרות|online|ב?איכות|גבוהה)""",
        RegexOption.IGNORE_CASE
    )
    private val CHANNEL_SEASON = Regex("""(?:^| )(?:עונה|season|s) ?(\d{1,2})(?: |$)""")

    /**
     * A channel or group named for the show ("הבריחה", "הבריחה עונה 2 מתורגם", "Shogun HD"), whose posts may say only
     * "פרק 5". Returns the season in the channel's name (0 when none), or null when the chat is not about this show.
     */
    fun seriesChannelSeason(channelTitle: String, titles: List<String?>): Int? {
        val name = normalize(channelTitle).map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").replace(MULTI_SPACE, " ").trim()
        val padded = " $name "
        for (raw in titles) {
            val t = raw?.let { normalize(it) }?.takeIf { it.isNotBlank() } ?: continue
            val at = padded.indexOf(" $t ")
            if (at < 0) continue
            val rest = (padded.substring(0, at) + " " + padded.substring(at + t.length + 2)).trim()
            if (rest.split(' ').any { it.isNotBlank() && !CHANNEL_EXTRA_WORD.matches(it) }) continue
            return CHANNEL_SEASON.find(" $rest ")?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
        return null
    }

    /**
     * Score for a post inside a channel named for the show: the channel supplies the title, the post must name the
     * episode ("S01E05", "ע1 פ5", "פרק 5", "Show - 05"). A bare episode number counts only for season 1 or the
     * season the channel is named for. 0 = not this episode.
     */
    fun channelEpisodeScore(fileName: String, caption: String, season: Int, episode: Int, channelSeason: Int): Int {
        if (channelSeason > 0 && channelSeason != season) return 0
        val (parsedSeason, parsedEpisode) = postEpisode(fileName, captionHeading(caption))
        if (parsedEpisode != episode) return 0
        val postSeason = parsedSeason ?: channelSeason.takeIf { it > 0 } ?: if (season == 1) 1 else return 0
        if (postSeason != season) return 0
        return if (parsedSeason != null) 75 else 65
    }

    // No lookbehind in these patterns: the phone app shares this file with iOS.
    private val CROSS = Regex("""(^|[^\dx])(\d{1,2})x(\d{2,3})([^\dp]|$)""", RegexOption.IGNORE_CASE)
    private val EN_EPISODE = Regex("""(^|[^a-z])(?:episode|ep|e)[\s._\-:#]{0,3}(\d{1,4})([^\dp]|$)""", RegexOption.IGNORE_CASE)
    private val SEASON_WORD = Regex("""(?:עונה|season)[\s._\-:]{0,3}(\d{1,2})""", RegexOption.IGNORE_CASE)
    private val PART_WORD = Regex("""(?:חלק|part|pt)[\s._\-:#]{0,3}\d{1,2}""", RegexOption.IGNORE_CASE)
    private val NUMBER_NOISE = Regex(
        """(?:19|20)\d{2}|\d{3,4}p|[xh]\.?26[45]|\d+(?:\.\d+)?\s?(?:gb|mb)|\d{3,4}x\d{3,4}|5\.1|7\.1|2\.0|aac\d?""",
        RegexOption.IGNORE_CASE
    )
    private val LONE_NUMBER = Regex("""(?:^|[^\d.])(\d{1,3})(?=[^\d.]|$)""")

    /** Season and episode a post names: "S01E05", "ע1 פ5", "1x05", "פרק 5", "Episode 5", or the one plain number in "Show - 07". */
    internal fun postEpisode(fileName: String, heading: String): Pair<Int?, Int?> {
        val name = fileName.replace(SIZE_SUFFIX, "")
        val sources = listOf(name, heading).filter { it.isNotBlank() }
        for (text in sources) {
            extractSeasonEpisode(text)?.let { return it.first to it.second }
            CROSS.find(text)?.let { m ->
                val s = m.groupValues[2].toInt()
                if (s in 1..40) return s to m.groupValues[3].toInt()
            }
        }
        val season = sources.firstNotNullOfOrNull { SEASON_WORD.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val episode = sources.firstNotNullOfOrNull { text ->
            val clean = text.replace(PART_WORD, " ")
            extractEpisodeOnly(clean) ?: EN_EPISODE.find(clean)?.groupValues?.get(2)?.toIntOrNull()
        } ?: run {
            val rest = name.replace(NUMBER_NOISE, " ").replace(PART_WORD, " ").replace(SEASON_WORD, " ")
            LONE_NUMBER.findAll(rest).map { it.groupValues[1].toInt() }.filter { it in 1..999 }.toList().singleOrNull()
        }
        return season to episode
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
            .replace(NIQQUD, "")
            .replace(APOSTROPHES, "")
            .replace(NOISE, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .lowercase()
}
