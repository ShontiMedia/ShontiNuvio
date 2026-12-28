package com.nuvio.tv.shonti.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicRadioTest {
    private fun song(artist: String, title: String, id: String = "$artist/$title") =
        MusicTrack(id = id, addonBase = "x", title = title, artist = artist)

    @Test
    fun `a song that is in the queue already is not offered again`() {
        val queue = listOf(song("Coldplay", "Yellow", id = "upload"), song("Adele", "Hello"))
        val found = listOf(
            song("Coldplay", "Yellow (Remastered 2020)"), song("Coldplay", "Clocks"), song("Keane", "Bedshaped"),
            song("Keane", "Bedshaped", id = "again"),
        )
        assertEquals(listOf("Clocks", "Bedshaped"), MusicRadio.pick(found, queue).map { it.title })
    }

    @Test
    fun `one artist does not fill the radio`() {
        val found = List(20) { song("Coldplay", "Song $it") } + song("Keane", "Bedshaped")
        val picked = MusicRadio.pick(found, emptyList())
        assertEquals(5, picked.count { it.artist == "Coldplay" })
        assertEquals("Keane", picked.last().artist)
    }

    @Test
    fun `a Deezer song becomes a Shonti Music one`() {
        val track = MusicRadio.parse(
            """{"data":[{"id":7,"title":"Tequila","duration":180,"artist":{"id":3618691,"name":"Omer Adam"},
                "album":{"id":9,"title":"Album","cover_xl":"https://cover"}},{"title":"no id"}]}""",
        ).mapNotNull(MusicRadio::track).single()
        assertEquals("dzt7", track.id)
        assertEquals("dzr3618691", track.artistId)
        assertEquals("dza9", track.albumId)
        assertEquals(180, track.durationSec)
        assertEquals("https://cover", track.artworkUrl)
        assertEquals(MusicLibrary.SHONTI_MUSIC_URL, track.addonBase)
    }

    @Test
    fun `an artist is found by name`() {
        val found = MusicRadio.parse("""{"data":[{"id":1,"name":"Queen Tribute"},{"id":412,"name":"Queen"}]}""")
        assertEquals(412L, MusicRadio.chooseArtist(listOf("queen"), found))
        assertNull(MusicRadio.chooseArtist(listOf("nobody"), found))
        val hebrew = MusicRadio.parse("""{"data":[{"id":3618691,"name":"Omer Adam"}]}""")
        assertEquals(3618691L, MusicRadio.chooseArtist(MusicSongMatch.artistWords("עומר אדם"), hebrew))
    }

    @Test
    fun `over its limit is a failure and not an empty radio`() {
        assertTrue(runCatching { MusicRadio.parse("""{"error":{"code":4,"message":"Quota limit exceeded"}}""") }.isFailure)
        assertFalse(runCatching { MusicRadio.parse("""{"data":[]}""") }.isFailure)
    }
}
