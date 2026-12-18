package com.nuvio.tv.livetv.sports

/** ShontiNuvio: takes scores out of replay and highlight titles while Hide scores is on (idea from EasyVOD). */
internal object SportsSpoilers {
    /** "3-1", "3 : 1", "112–108". */
    private val SCORE_PAIR = Regex("""\b\d{1,3}\s*[-–—:]\s*\d{1,3}\b""")
    /** "Lakers 112, Celtics 108": a team name then its points. */
    private val NAMED_SCORES = Regex("""(\p{L}[\p{L}.' ]*?)\s+\d{1,3}(\s*[,;]\s*\p{L}[\p{L}.' ]*?)\s+\d{1,3}\b""")

    fun mask(title: String): String {
        var out = SCORE_PAIR.replace(title, "•–•")
        out = NAMED_SCORES.replace(out) { m -> m.groupValues[1] + m.groupValues[2] }
        return out
    }
}
