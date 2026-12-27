package com.nuvio.tv.shonti.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLyricsTest {
    private fun record(title: String, artist: String, sec: Double, timed: String? = null, plain: String? = "words") =
        LyricsRecord(title, artist, sec, timed, plain)

    @Test
    fun `reads times, repeated lines, word times and the offset`() {
        val lines = MusicLyrics.parseTimed("[ar: Coldplay]\n[00:10.50] Look\n[01:02.5][00:20.123] <00:20.12> Chorus\n[00:30.00]\nno time")
        assertEquals(listOf(10_500L, 20_123L, 30_000L, 62_500L), lines.map { it.atMs })
        assertEquals(listOf("Look", "Chorus", "", "Chorus"), lines.map { it.text })
        assertEquals(9_500L, MusicLyrics.parseTimed("[offset:+500]\n[00:10.00] Look").single().atMs)
    }

    @Test
    fun `knows the line being sung`() {
        val lines = MusicLyrics.parseTimed("[00:10.00] a\n[00:20.00] b")
        assertEquals(-1, MusicLyrics.lineAt(lines, 9_999))
        assertEquals(0, MusicLyrics.lineAt(lines, 10_000))
        assertEquals(1, MusicLyrics.lineAt(lines, 500_000))
        assertEquals(-1, MusicLyrics.lineAt(MusicLyrics.parsePlain("a\nb"), 500_000))
    }

    @Test
    fun `plain words keep single gaps, and nothing to show is nothing`() {
        assertEquals(listOf("a", "", "b"), MusicLyrics.parsePlain("\na\n\n\nb\n").map { it.text })
        assertNull(MusicLyrics.read(record("x", "y", 1.0, timed = "[00:01.00]", plain = null)))
        assertNull(MusicLyrics.read(record("x", "y", 1.0, plain = "  ")))
        assertEquals("words", MusicLyrics.read(record("x", "y", 1.0, timed = "[00:01.00]"))?.lines?.single()?.text)
    }

    @Test
    fun `the times count only when the playing sound has that length`() {
        val timed = SongLyrics(MusicLyrics.parseTimed("[00:10.00] a"), 200.0)
        assertTrue(timed.timedFor(203_000))
        assertTrue(timed.timedFor(0))
        assertFalse(timed.timedFor(230_000))
        assertFalse(SongLyrics(MusicLyrics.parsePlain("a"), 200.0).timedFor(200_000))
    }

    @Test
    fun `picks the same song, timed and closest in length`() {
        val t = "[00:01.00] a"
        val right = record("Yellow (Remastered)", "Coldplay", 268.0, t)
        val found = listOf(
            record("Yellow Submarine", "Coldplay", 267.0, t),
            record("Yellow", "Someone Else", 267.0, t),
            record("Yellow", "Coldplay", 267.0),
            record("Yellow", "Coldplay", 300.0, t),
            right,
        )
        assertEquals(right, MusicLyrics.pick(found, "Yellow", "Coldplay", 267))
        assertNull(MusicLyrics.pick(found.take(2), "Yellow", "Coldplay", 267))
    }

    @Test
    fun `an artist in the other alphabet counts only with the same length`() {
        val found = listOf(record("תל אביב", "עומר אדם", 219.0))
        assertEquals(found[0], MusicLyrics.pick(found, "תל אביב", "Omer Adam", 218))
        assertNull(MusicLyrics.pick(found, "תל אביב", "Omer Adam", 180))
        assertNull(MusicLyrics.pick(found, "תל אביב", "Omer Adam", 0))
    }

    @Test
    fun `sends each different line once`() {
        assertEquals(listOf("a", "b"), MusicLyrics.toTranslate(MusicLyrics.parsePlain("a\n\nb\na")))
        assertEquals(250, MusicLyrics.toTranslate((1..400).map { LyricsLine(null, "line $it") }).size)
        assertTrue(MusicLyrics.isHebrewSong(MusicLyrics.parsePlain("שלום\nעולם\nhey")))
        assertFalse(MusicLyrics.isHebrewSong(MusicLyrics.parsePlain("hey\nyou")))
    }
}
