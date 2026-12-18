package com.nuvio.app.shonti

/**
 * Shonti (2026-12-18): a Telegram file is only put first as "dubbed" when it is the same film. Telegram add-ons
 * (StreamGram, Stremiogram) sometimes answer with another film of the same name, e.g. "ספיידרמן ממד העכביש 2018
 * מדובב" for Spider-Man: Brand New Day (2026). The film's year is taken from the other sources (debrid and free
 * release names nearly always carry it); a dubbed file that names only other years is not pinned first.
 * Upload dates such as "23/12/2023" are ignored. One year either way is allowed (festival vs. release year).
 */
object ShontiYearGuard {
    private val date = Regex("""\d{1,2}[/.\-]\d{1,2}[/.\-](19|20)\d{2}""")
    private val year = Regex("""(?<!\d)(19[2-9]\d|20[0-4]\d)(?!\d)""")

    fun yearsIn(text: String): Set<Int> =
        year.findAll(date.replace(text, " ")).map { it.value.toInt() }.toSet()

    /** The year most other sources agree on, or null when there is no clear majority (at least 2 sources). */
    fun expectedYear(otherTexts: List<String>): Int? {
        val counts = otherTexts.flatMap { yearsIn(it) }.groupingBy { it }.eachCount()
        val sorted = counts.entries.sortedByDescending { it.value }
        val top = sorted.firstOrNull() ?: return null
        val second = sorted.getOrNull(1)?.value ?: 0
        return if (top.value >= 2 && top.value >= second * 2) top.key else null
    }

    /** True when [text] names a year and none is within one year of [expected]. */
    fun isOtherFilm(text: String, expected: Int?): Boolean {
        if (expected == null) return false
        val years = yearsIn(text)
        return years.isNotEmpty() && years.none { kotlin.math.abs(it - expected) <= 1 }
    }
}
