package com.nuvio.app.features.music

/**
 * Whether a file is the song that was asked for, by names only (a debrid cloud says nothing about a file's length).
 * Strict on purpose: a wrong song is worse than the YouTube one, so any extra word that isn't known to be harmless
 * ("Live", "Remix", "Taylor's Version") has to be on both sides.
 */
internal object MusicSongMatch {
    private val BRACKETS = Regex("""[(\[]([^)\]]*)[)\]]""")
    private val GUEST = Regex("""\s(?:feat|ft|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val GUEST_START = Regex("""^\s*(?:feat|ft|featuring|with)\b""", RegexOption.IGNORE_CASE)
    private val ARTIST_BREAK = Regex("""\s*(?:,|;|\s(?:feat|ft|featuring|with)\b)""", RegexOption.IGNORE_CASE)
    /** Words that name the same recording. */
    private val HARMLESS = setOf(
        "remaster", "remastered", "album", "single", "version", "original", "explicit", "clean", "mono", "stereo",
        "official", "audio", "flac", "mp3", "hq", "digital", "bonus", "track",
    )
    /** Words that name another recording of the song; an album called this holds other recordings too. */
    private val OTHER_RECORDING = setOf(
        "live", "remix", "remixes", "remixed", "acoustic", "instrumental", "instrumentals", "karaoke", "demo", "demos",
        "cover", "covers", "tribute", "unplugged", "slowed", "sped", "nightcore", "orchestral",
    )
    private const val ACCENTED = "àáâãäåçèéêëìíîïñòóôõöùúûüýÿ"
    private const val PLAIN = "aaaaaaceeeeiiiinooooouuuuyy"

    fun hasHebrew(text: String): Boolean = text.any { it in 'א'..'ת' }

    /** [fileTitles]: ways to read the file's title. [folder]: the album / torrent name the file is in. */
    fun matches(title: String, artist: String, album: String?, fileTitles: List<String>, fileName: String, folder: String): Boolean {
        val song = titleWords(title)
        val by = artistWords(artist)
        if (song.isEmpty() || by.isEmpty()) return false
        if (fileTitles.none { titleWords(it).let { w -> w == song || w == by + song || w == listOf("the") + by + song || w == song + by } }) return false
        if (!words(folder).holds(by) && !words(fileName).holds(by)) return false
        val wanted = otherRecording(title) + otherRecording(album.orEmpty())
        val found = otherRecording(fileName) + otherRecording(folder)
        // A song from a live album is live also when only the album says so, on either side.
        return wanted.isEmpty() == found.isEmpty() && otherRecording(title).all { it in found }
    }

    /** "Yellow (feat. X) - Remastered 2011" -> [yellow]; "Yellow (Live)" -> [yellow, live]. */
    fun titleWords(title: String): List<String> {
        val open = BRACKETS.replace(title) { m ->
            val inside = m.groupValues[1]
            if (GUEST_START.containsMatchIn(inside) || harmless(inside)) " " else " $inside "
        }
        val parts = GUEST.replace(open, "").split(" - ")
        return parts.filterIndexed { i, part -> i == 0 || !harmless(part) }.flatMap(::words)
    }

    /** The main artist: guests and further names after a comma are written differently everywhere. */
    fun artistWords(artist: String): List<String> =
        words(ARTIST_BREAK.split(artist, limit = 2).first()).let { if (it.size > 1 && it.first() == "the") it.drop(1) else it }

    private fun otherRecording(text: String): Set<String> = words(text).filterTo(mutableSetOf()) { it in OTHER_RECORDING }

    private fun harmless(part: String): Boolean {
        val w = words(part)
        return w.isEmpty() || (w.any { it in HARMLESS } && w.all { it in HARMLESS || it.all(Char::isDigit) })
    }

    fun words(text: String): List<String> = buildString {
        for (c in text.lowercase()) {
            val accent = ACCENTED.indexOf(c)
            when {
                accent >= 0 -> append(PLAIN[accent])
                c == '\'' || c == '’' -> Unit
                c.isLetterOrDigit() -> append(c)
                c == '&' -> append(" and ")
                else -> append(' ')
            }
        }
    }.split(' ').filter { it.isNotEmpty() }

    private fun List<String>.holds(part: List<String>): Boolean = windowed(part.size).any { it == part }
}
