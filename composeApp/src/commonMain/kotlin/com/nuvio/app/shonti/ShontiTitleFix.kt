package com.nuvio.app.shonti

/**
 * ShontiNuvio: a Hebrew name written twice with nothing between ("העקידההעקידה", TMDB's own Hebrew entry for
 * The Binding, 2026-12-19) is said once. Hebrew only and at least 3 letters a half, so names like "Coco",
 * "Bora Bora" or "קוקו" stay as they are. Same rule as the TV app and the site's meta-he undoubledName.
 */
object ShontiTitleFix {
    fun hasHebrew(text: String?): Boolean = text != null && text.any { it.code in 0x05D0..0x05EA }

    fun undoubled(name: String): String {
        val s = name.trim()
        if (s.length < 6 || s.length % 2 != 0 || !hasHebrew(s)) return name
        val half = s.substring(0, s.length / 2)
        return if (half == s.substring(s.length / 2)) half else name
    }
}
