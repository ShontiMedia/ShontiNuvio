package com.nuvio.app.shonti.dub

/** One spoken line. Times are the subtitle file's own; the viewer's subtitle delay is added when it plays. */
internal data class ShontiDubLine(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** True when it follows another person's words in the same subtitle ("מה שמך? - פיטר"). */
    val answers: Boolean = false,
)

/** Turns Hebrew subtitle cues into lines a voice can read: no tags, songs or sound descriptions. */
internal object ShontiDubText {
    private val directionMarks = Regex("[\u200b-\u200f\u202a-\u202e\u2060-\u2069\ufeff]")
    private val tags = Regex("<[^>]*>|\\{[^}]*\\}")
    private val descriptions = Regex("\\[[^\\]]*\\]|\\([^)]*\\)")
    private val points = Regex("[\u0591-\u05bd\u05bf\u05c1\u05c2\u05c4\u05c5\u05c7]")
    private val dashStart = Regex("^\\s*[-\u2013\u2014\u05be]\\s*")
    private val inlineTurn = Regex("(?<=[.?!\u2026][\"']?)\\s+[-\u2013\u2014]\\s*(?=[\"']?[\u05d0-\u05ea])")
    private val spaces = Regex("\\s+")
    private val number = Regex("\\d+(?:,\\d{3})*(?:\\.\\d+)?")
    private val clock = Regex("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)")
    private val prefixedNumber = Regex("(?<![\u05d0-\u05ea])([\u05d5\u05d1\u05db\u05dc\u05de\u05e9\u05d4]{1,2})[-\u2013](\\d)")
    private val acronym = Regex("(?<![A-Za-z])[A-Z]{2,5}(?![A-Za-z])")

    fun hasHebrew(text: String): Boolean = text.any { it in '\u05d0'..'\u05ea' }

    /** True when most of [cues] are Hebrew: other languages can't be read by this voice. */
    fun isHebrew(cues: List<Triple<Long, Long, String>>): Boolean =
        cues.isNotEmpty() && cues.count { hasHebrew(it.third) } * 2 > cues.size

    fun lines(cues: List<Triple<Long, Long, String>>): List<ShontiDubLine> {
        val result = ArrayList<ShontiDubLine>(cues.size)
        for ((start, end, raw) in cues.sortedBy { it.first }) {
            if ('\u266a' in raw || '\u266b' in raw || end <= start) continue
            val rows = raw.replace(directionMarks, "").replace(tags, "").replace(descriptions, " ")
                .replace(inlineTurn, "\n- ")
                .split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            // A dash after the first row = another person answers: each gets a share of the time by text length.
            val turns = ArrayList<StringBuilder>()
            val split = rows.drop(1).any { dashStart.containsMatchIn(it) }
            for (row in rows) {
                val body = row.replace(dashStart, "")
                if (turns.isEmpty() || (split && dashStart.containsMatchIn(row))) {
                    turns += StringBuilder(body)
                } else {
                    turns.last().append(' ').append(body)
                }
            }
            val spoken = turns.map { speakable(it.toString()) }.filter(::hasHebrew)
            val total = spoken.sumOf { it.length }
            if (total == 0) continue
            var from = start
            for ((turn, text) in spoken.withIndex()) {
                val to = from + (end - start) * text.length / total
                result += ShontiDubLine(result.size, from, to, text, answers = turn > 0)
                from = to
            }
        }
        return result
    }

    /** Who says it, when the Hebrew itself tells: "אני שמחה" or "אני חושב". Unknown for most lines. */
    fun saidBy(text: String): ShontiDubGender {
        val words = text.split(notLetters)
        for (at in words.indices) {
            if (words[at] !in SELF) continue
            val word = words.drop(at + 1).firstOrNull { it !in FILLERS } ?: continue
            when {
                word.isEmpty() || word in AMBIGUOUS -> continue
                word in MEN_ADJECTIVES || manVerb.matches(word) -> return ShontiDubGender.MAN
                womanVerb.matches(word) || (word.last() in "הת" && lastForm(word.dropLast(1)) in MEN_ADJECTIVES) ->
                    return ShontiDubGender.WOMAN
            }
        }
        return ShontiDubGender.UNKNOWN
    }

    /** "צריכ" from "צריכה" back to "צריך". */
    private fun lastForm(stem: String): String {
        val at = "כמנפצ".indexOf(stem.lastOrNull() ?: return stem)
        return if (at < 0) stem else stem.dropLast(1) + "ךםןףץ"[at]
    }

    private val notLetters = Regex("[^\u05d0-\u05ea']+")
    private val manVerb = Regex("[\u05d0-\u05ea]ו[\u05d0-\u05ea][\u05d0-\u05d3\u05d5-\u05e9]|מ[\u05d0-\u05ea]{2,3}[\u05d0-\u05d3\u05d5-\u05d8\u05da-\u05dc\u05df-\u05e9]")
    private val womanVerb = Regex("[\u05d0-\u05ea]ו[\u05d0-\u05ea]{1,2}ת|[מנ][\u05d0-\u05ea]{2,4}ת")
    private val SELF = setOf("אני", "ואני", "שאני", "כשאני", "ושאני", "אנוכי")
    private val FILLERS = setOf(
        "לא", "גם", "ממש", "כבר", "רק", "כל", "כך", "פשוט", "תמיד", "עדיין", "מאוד", "די", "באמת", "בטח", "קצת", "כן", "עוד",
    )
    private val AMBIGUOUS = setOf(
        "אוכל", "יותר", "אולי", "אותך", "אותי", "אותו", "אותם", "אותן", "אותה", "מאות", "מחר", "מיד", "מכאן", "מזמן", "ממך", "מהיום", "מפה", "מפחד", "מוות", "נחת", "מתחת", "מבית", "מול", "מתי",
        "מעכשיו", "מכל", "משם", "מישהו", "משהו", "מצד", "מספר", "מלך", "מורה", "מנהל", "רופא", "שוטר", "שומר",
    )
    private val MEN_ADJECTIVES = setOf(
        "שמח", "בטוח", "עייף", "צריך", "יכול", "מוכן", "עסוק", "רעב", "עצוב", "רגיל", "לבוש", "גרוש", "בודד", "מסוגל", "חייב",
        "מצטער", "נרגש", "אחראי", "גר", "זקוק", "אסיר", "שיכור", "צמא", "חופשי", "נשוי",
    )

    private fun speakable(text: String): String = numbersToWords(
        text.replace(points, "")
            .replace('\u05be', '-')
            .replace('\u05f3', '\'').replace('\u05f4', '"')
            .replace(" / ", " ")
            .replace(prefixedNumber, "$1$2")
            .replace(acronym) { match -> match.value.map { LETTERS.getValue(it) }.joinToString(" ") },
    ).replace(spaces, " ").trim()

    internal fun numbersToWords(text: String): String {
        if (text.none { it.isDigit() }) return text
        val withClocks = text.replace(clock) { match ->
            val minutes = match.groupValues[2].toInt()
            val hour = match.groupValues[1].toInt()
            if (minutes == 0) cardinal(hour.toLong()) else cardinal(hour.toLong()) + " ו" + cardinal(minutes.toLong())
        }
        return withClocks.replace(number) { match ->
            val digits = match.value.replace(",", "")
            val whole = digits.substringBefore('.')
            // Codes and phone numbers are read digit by digit.
            val words = if (whole.length > 9 || (whole.length > 1 && whole[0] == '0')) {
                whole.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")
            } else {
                val next = withClocks.substring(match.range.last + 1).trimStart(' ', '-')
                cardinal(whole.toLong(), masculine = next.substringBefore(' ').trimEnd('.', ',', '?', '!').endsWith("ים") &&
                    next.substringBefore(' ').trimEnd('.', ',', '?', '!') !in FEMININE_IM)
            }
            val fraction = digits.substringAfter('.', "")
            val spokenFraction = if (fraction.isEmpty()) "" else
                " נקודה " + fraction.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")
            val glued = match.range.first > 0 && withClocks[match.range.first - 1].isLetter()
            (if (glued) "" else " ") + words + spokenFraction + " "
        }.replace("%", " אחוז ").replace(spaces, " ").replace(Regex(" ([.,!?;:])"), "$1").trim()
    }

    internal fun cardinal(value: Long, masculine: Boolean = false): String {
        val units = if (masculine) MASCULINE else FEMININE
        return when {
            value <= 10 -> units[value.toInt()]
            value < 20 -> if (masculine) {
                (if (value == 12L) "שנים" else units[(value - 10).toInt()]) + " עשר"
            } else {
                (if (value == 12L) "שתים" else units[(value - 10).toInt()]) + " עשרה"
            }
            value < 100 -> TENS[(value / 10).toInt()] + tail(value % 10, masculine)
            value < 1_000 -> when (val hundreds = (value / 100).toInt()) {
                1 -> "מאה"
                2 -> "מאתיים"
                else -> FEMININE[hundreds] + " מאות"
            } + tail(value % 100, masculine)
            value < 1_000_000 -> when (val thousands = value / 1_000) {
                1L -> "אלף"
                2L -> "אלפיים"
                in 3L..10L -> THOUSANDS[thousands.toInt() - 3] + " אלפים"
                else -> cardinal(thousands, masculine = true) + " אלף"
            } + tail(value % 1_000, masculine)
            else -> when (val millions = value / 1_000_000) {
                1L -> "מיליון"
                2L -> "שני מיליון"
                else -> cardinal(millions, masculine = true) + " מיליון"
            } + tail(value % 1_000_000, masculine)
        }
    }

    /** The rest of a number; "ו" goes before its last word group only. */
    private fun tail(rest: Long, masculine: Boolean): String = when {
        rest == 0L -> ""
        rest <= 20 || (rest < 100 && rest % 10 == 0L) || (rest < 1_000 && rest % 100 == 0L) ->
            " ו" + cardinal(rest, masculine)
        else -> " " + cardinal(rest, masculine)
    }

    private val FEMININE =
        listOf("אפס", "אחת", "שתיים", "שלוש", "ארבע", "חמש", "שש", "שבע", "שמונה", "תשע", "עשר")
    private val MASCULINE =
        listOf("אפס", "אחד", "שניים", "שלושה", "ארבעה", "חמישה", "שישה", "שבעה", "שמונה", "תשעה", "עשרה")
    private val TENS =
        listOf("", "", "עשרים", "שלושים", "ארבעים", "חמישים", "שישים", "שבעים", "שמונים", "תשעים")
    private val THOUSANDS =
        listOf("שלושת", "ארבעת", "חמשת", "ששת", "שבעת", "שמונת", "תשעת", "עשרת")
    private val FEMININE_IM = setOf("שנים", "נשים", "מילים", "פעמים", "ביצים", "ערים", "אבנים", "דרכים")
    private val LETTERS = mapOf(
        'A' to "איי", 'B' to "בי", 'C' to "סי", 'D' to "די", 'E' to "אי", 'F' to "אף", 'G' to "ג'י",
        'H' to "אייץ'", 'I' to "איי", 'J' to "ג'יי", 'K' to "קיי", 'L' to "אל", 'M' to "אם", 'N' to "אן",
        'O' to "או", 'P' to "פי", 'Q' to "קיו", 'R' to "אר", 'S' to "אס", 'T' to "טי", 'U' to "יו",
        'V' to "וי", 'W' to "דאבל יו", 'X' to "אקס", 'Y' to "וואי", 'Z' to "זי",
    )
}
