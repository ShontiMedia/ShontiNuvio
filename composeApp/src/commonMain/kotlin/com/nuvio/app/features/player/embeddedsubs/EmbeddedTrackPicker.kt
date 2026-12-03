package com.nuvio.app.features.player.embeddedsubs

/**
 * ShontiNuvio: which subtitle track inside a video is sent to be translated to Hebrew.
 *
 * Only languages our translation engine takes (the /subs upload list, publicSite.ts UPLOAD_LANGS), English first.
 * Forced tracks (only the foreign-language bits) and commentary are never sent. A file that already carries a Hebrew
 * track needs nothing. Pure Kotlin, shared with the phone app.
 */
object EmbeddedTrackPicker {
    /** Upload language codes of the server, in order of preference. */
    private val PREFERRED = listOf("eng", "spa", "fre", "ger", "ita", "por", "rus", "tur", "ara", "gre", "kor", "jpn", "chi")

    /** ISO 639-2/T, 639-1 and common aliases -> the server's code. */
    private val ALIASES = mapOf(
        "en" to "eng", "es" to "spa", "fr" to "fre", "fra" to "fre", "de" to "ger", "deu" to "ger",
        "it" to "ita", "pt" to "por", "ru" to "rus", "tr" to "tur", "ar" to "ara", "el" to "gre",
        "ell" to "gre", "ko" to "kor", "ja" to "jpn", "zh" to "chi", "zho" to "chi",
    )

    private val HEBREW = setOf("heb", "he", "iw")

    private val SIGNS_ONLY = Regex("""\bsigns?\b|\bsongs?\b|\bforced\b|\bfull\s*signs\b""", RegexOption.IGNORE_CASE)

    /** The server's language code of [track], or null when it is not one we translate from. */
    fun serverLanguage(track: MatroskaTextTrackReader.TextTrack): String? {
        // Anime remuxes often tag the English dialogue track "jpn" (the audio's language) and name it "English".
        if (track.name?.contains("english", true) == true) return "eng"
        val candidates = listOfNotNull(
            track.languageIetf?.substringBefore('-')?.lowercase(),
            track.language.lowercase(),
        )
        for (c in candidates) {
            val code = ALIASES[c] ?: c
            if (code in PREFERRED) return code
        }
        return null
    }

    fun isHebrew(track: MatroskaTextTrackReader.TextTrack): Boolean =
        track.language.lowercase() in HEBREW ||
            track.languageIetf?.substringBefore('-')?.lowercase() in HEBREW ||
            track.name?.let { it.contains("hebrew", true) || it.contains("עברית") } == true

    /** The best track to translate, or null (none in a language we take, or the file already has Hebrew). */
    fun pick(tracks: List<MatroskaTextTrackReader.TextTrack>): MatroskaTextTrackReader.TextTrack? {
        if (tracks.any { isHebrew(it) && !it.forced }) return null
        val usable = tracks.filter {
            it.isText && !it.forced && !it.commentary && serverLanguage(it) != null &&
                // "Signs & Songs" / "Forced" tracks carry only on-screen text, not the dialogue.
                it.name?.let { n -> SIGNS_ONLY.containsMatchIn(n) } != true
        }
        return usable.minWithOrNull(
            compareBy<MatroskaTextTrackReader.TextTrack> { PREFERRED.indexOf(serverLanguage(it)) }
                // Plain dialogue first: SDH lines are cleaned on the server, but a regular track needs less of it.
                .thenBy { if (it.hearingImpaired) 1 else 0 }
                // SRT before ASS (ASS often splits one line into styled pieces).
                .thenBy { if (it.codecId.equals("S_TEXT/UTF8", true)) 0 else 1 }
                .thenBy { it.number },
        )
    }
}
