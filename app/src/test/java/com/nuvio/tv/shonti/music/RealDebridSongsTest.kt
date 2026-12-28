package com.nuvio.tv.shonti.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RealDebridSongsTest {
    private fun torrent(name: String, status: String = "downloaded", links: Int = 1) =
        RdTorrent(id = name, filename = name, status = status, links = List(links) { "https://real-debrid.com/d/$it" })

    @Test
    fun `films and series are not opened, and likely music comes first`() {
        val names = listOf(
            "The.Movie.2020.1080p.WEB-DL.x264", "Show.S01E02.HDTV", "Show Season 2", "Film.mkv",
            "Some Folder", "Coldplay - Parachutes (2000) [FLAC]",
        )
        assertEquals(
            listOf("Coldplay - Parachutes (2000) [FLAC]", "Some Folder"),
            RealDebridSongs.worthOpening(names.map { torrent(it) }).map { it.filename },
        )
    }

    @Test
    fun `unfinished torrents are left alone`() {
        assertTrue(RealDebridSongs.worthOpening(listOf(torrent("Album [FLAC]", status = "downloading"), torrent("Album [MP3]", links = 0))).isEmpty())
    }

    @Test
    fun `each chosen song gets its own link`() {
        val files = listOf(
            RdFile(1, "/01 One.flac", 10, selected = 1),
            RdFile(2, "/cover.jpg", 1, selected = 0),
            RdFile(3, "/booklet.pdf", 1, selected = 1),
            RdFile(4, "/02 Two.flac", 10, selected = 1),
        )
        val songs = RealDebridSongs.of(RdTorrent("a", "Album", "downloaded", files, listOf("l1", "l3", "l4")))
        assertEquals(listOf("/01 One.flac" to "l1", "/02 Two.flac" to "l4"), songs.map { (f, l) -> f.path to l })
    }

    @Test
    fun `an archive of the whole album has no songs to play`() {
        val files = listOf(RdFile(1, "/01 One.flac", 10, 1), RdFile(2, "/02 Two.flac", 10, 1))
        assertTrue(RealDebridSongs.of(RdTorrent("a", "Album", "downloaded", files, listOf("rar"))).isEmpty())
    }
}
