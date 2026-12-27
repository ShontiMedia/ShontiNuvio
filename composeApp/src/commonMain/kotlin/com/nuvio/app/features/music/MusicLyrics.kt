package com.nuvio.app.features.music

/** One line of a song. [atMs]: when it is sung, when that is known. An empty timed line is a stretch without words. */
internal data class LyricsLine(val atMs: Long?, val text: String)

internal data class SongLyrics(val lines: List<LyricsLine>, val durationSec: Double) {
    /** The times fit the sound that plays: another cut of the song (a clip with an intro) is out of step. */
    fun timedFor(playingMs: Long): Boolean = lines.any { it.atMs != null } &&
        (playingMs <= 0 || durationSec <= 0 || kotlin.math.abs(playingMs / 1000.0 - durationSec) <= MusicLyrics.SAME_LENGTH_SEC)
}

/** One answer from the lyrics library. */
internal data class LyricsRecord(
    val title: String,
    val artist: String,
    val durationSec: Double,
    val timed: String?,
    val plain: String?,
)

/** Reads and picks lyrics; no network here. */
internal object MusicLyrics {
    const val SAME_LENGTH_SEC = 5.0

    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    /** "[01:02.50] words" lines, in the order they are sung. */
    fun parseTimed(text: String): List<LyricsLine> {
        // By the format's rule a positive offset shows the words earlier.
        val offset = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return text.lines().flatMap { raw ->
            val times = TIME.findAll(raw).toList()
            val words = WORD_TIME.replace(TIME.replace(raw, ""), "").trim()
            times.map { m ->
                val (min, sec, part) = m.destructured
                val ms = min.toLong() * 60_000 + sec.toLong() * 1000 + part.padEnd(3, '0').toLong()
                LyricsLine((ms - offset).coerceAtLeast(0), words)
            }
        }.sortedBy { it.atMs }
    }

    fun parsePlain(text: String): List<LyricsLine> =
        text.trim().lines().map { LyricsLine(null, it.trim()) }
            .let { all -> all.filterIndexed { i, line -> line.text.isNotEmpty() || all.getOrNull(i - 1)?.text?.isNotEmpty() == true } }

    fun read(record: LyricsRecord): SongLyrics? {
        val timed = record.timed?.let(::parseTimed).orEmpty()
        val lines = if (timed.any { it.text.isNotEmpty() }) timed else record.plain?.let(::parsePlain).orEmpty()
        return SongLyrics(lines, record.durationSec).takeIf { lines.any { line -> line.text.isNotEmpty() } }
    }

    /** The answer for this song out of a search: the same name, timed first, then the closest length. */
    fun pick(found: List<LyricsRecord>, title: String, artist: String, durationSec: Int): LyricsRecord? {
        val song = MusicSongMatch.titleWords(title)
        val by = MusicSongMatch.artistWords(artist)
        fun off(r: LyricsRecord) = if (durationSec > 0) kotlin.math.abs(r.durationSec - durationSec) else 0.0
        return found.filter { r ->
            if (r.timed.isNullOrBlank() && r.plain.isNullOrBlank()) return@filter false
            if (MusicSongMatch.titleWords(r.title) != song) return@filter false
            val sameArtist = MusicSongMatch.words(r.artist).let { w -> by.isNotEmpty() && w.containsAll(by) }
            // The same artist can be written in Hebrew here and in English there: then the length has to agree.
            sameArtist || (MusicSongMatch.hasHebrew(r.artist) != MusicSongMatch.hasHebrew(artist) && durationSec > 0 && off(r) <= SAME_LENGTH_SEC)
        }.minWithOrNull(
            compareBy<LyricsRecord> { it.timed.isNullOrBlank() || off(it) > SAME_LENGTH_SEC }.thenBy { off(it) },
        )
    }

    /** The line being sung at [positionMs]; -1 before the first one. */
    fun lineAt(lines: List<LyricsLine>, positionMs: Long): Int = lines.indexOfLast { it.atMs != null && it.atMs <= positionMs }

    /** What goes to the translation: every different line once (a chorus is not translated three times). */
    fun toTranslate(lines: List<LyricsLine>): List<String> {
        var chars = 0
        return lines.map { it.text }.filter { it.isNotEmpty() }.distinct().take(MAX_LINES)
            .takeWhile { chars += it.length; chars <= MAX_CHARS }
    }

    fun isHebrewSong(lines: List<LyricsLine>): Boolean {
        val words = lines.filter { it.text.isNotEmpty() }
        return words.count { MusicSongMatch.hasHebrew(it.text) } * 2 > words.size
    }

    // The limits of our site's translation.
    private const val MAX_LINES = 250
    private const val MAX_CHARS = 12_000
}
