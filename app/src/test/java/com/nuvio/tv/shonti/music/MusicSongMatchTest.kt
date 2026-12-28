package com.nuvio.tv.shonti.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSongMatchTest {
    private fun match(
        title: String,
        artist: String,
        file: String,
        folder: String,
        album: String? = null,
        readAs: List<String> = listOf(DebridCloudMusic.cleanSongTitle(file, DebridCloudMusic.parseAlbumName(folder).artist)),
    ) = MusicSongMatch.matches(title, artist, album, readAs, file, folder)

    @Test
    fun `finds the song under the usual file names`() {
        assertTrue(match("Paradise", "Coldplay", "03 - Coldplay - Paradise.flac", "Coldplay - Mylo Xyloto (2011) [FLAC]"))
        assertTrue(match("Paradise", "Coldplay", "03-coldplay-paradise.mp3", "Coldplay-Mylo_Xyloto-2011"))
        assertTrue(match("Paradise", "Coldplay", "Coldplay - Paradise.mp3", "Best of 2011"))
        assertTrue(match("Don't Panic", "Coldplay", "01. Don’t Panic.flac", "Coldplay - Parachutes"))
        assertTrue(match("Déjà Vu (feat. JAY-Z)", "Beyoncé", "02 Deja Vu.mp3", "Beyonce - B'Day (2006)"))
        assertTrue(match("Here Comes The Sun - Remastered 2009", "The Beatles", "07 Here Comes the Sun.flac", "Beatles - Abbey Road"))
        assertTrue(match("Cecilia", "Simon & Garfunkel", "05 Cecilia.flac", "Simon and Garfunkel - Bridge Over Troubled Water"))
    }

    @Test
    fun `another song or another artist is not it`() {
        assertFalse(match("Yellow", "Coldplay", "05 Yellow Submarine.flac", "Coldplay - Parachutes"))
        assertFalse(match("Hello", "Adele", "01 Hello.flac", "Lionel Richie - Can't Slow Down"))
        assertFalse(match("One", "U2", "01 One.flac", "Metallica - And Justice for All"))
        assertFalse(match("", "Coldplay", "05 .flac", "Coldplay - Parachutes"))
    }

    @Test
    fun `another recording of the song is not it, in both directions`() {
        assertFalse(match("Yellow", "Coldplay", "05 Yellow (Live).flac", "Coldplay - Parachutes"))
        assertFalse(match("Yellow", "Coldplay", "05 Yellow.flac", "Coldplay - Live 2003"))
        assertFalse(match("Yellow (Live)", "Coldplay", "05 Yellow.flac", "Coldplay - Parachutes"))
        assertFalse(match("Style (Taylor's Version)", "Taylor Swift", "03 Style.flac", "Taylor Swift - 1989"))
        assertFalse(match("Yellow", "Coldplay", "Yellow (Tiesto Remix).mp3", "Coldplay - Singles"))
        assertTrue(match("Yellow", "Coldplay", "05 Yellow.flac", "Coldplay - Live 2003", album = "Live 2003"))
    }

    @Test
    fun `a number can belong to the name`() {
        val file = "7 rings.flac"
        assertTrue(match("7 rings", "Ariana Grande", file, "Ariana Grande - thank u, next", readAs = listOf("rings", "7 rings")))
    }

    @Test
    fun `knows Hebrew`() {
        assertTrue(MusicSongMatch.hasHebrew("תל אביב"))
        assertFalse(MusicSongMatch.hasHebrew("Tel Aviv"))
    }
}
