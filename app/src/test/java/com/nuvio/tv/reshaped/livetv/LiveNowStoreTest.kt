package com.nuvio.tv.reshaped.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNowStoreTest {
    private val hour = 60L * 60 * 1000
    private val now = 1_798_300_000_000L

    private fun channel(name: String, group: String = "ישראל") =
        LiveTvChannel(id = name, name = name, streamUrl = "http://list/$name", logoUrl = null, group = group)

    private fun programme(title: String, from: Long, to: Long) =
        LiveTvProgramme(title = title, startEpochMs = from, stopEpochMs = to)

    private fun saved(name: String, vararg programmes: LiveTvProgramme) =
        LiveNowSaved(channel(name), programmes.toList(), canPreview = true)

    @Test
    fun `favourites come first, then the last watched, then the list`() {
        val shown = listOf("a", "b", "c", "d", "e").map(::channel)
        val picked = LiveNowStore.pick(
            shown = shown,
            favoriteUrls = setOf("http://list/d"),
            recentUrls = listOf("http://list/e", "http://list/gone", "http://list/b", "http://list/d"),
            max = 4,
        )
        assertEquals(listOf("d", "e", "b", "a"), picked.map { it.name })
    }

    @Test
    fun `adult channels never reach Home, even as favourites`() {
        val adult = listOf(channel("XXX 1"), channel("ערוץ", group = "מבוגרים"), channel("Night 18+"))
        val picked = LiveNowStore.pick(
            shown = adult + channel("כאן 11"),
            favoriteUrls = adult.map { it.streamUrl }.toSet(),
            recentUrls = adult.map { it.streamUrl },
        )
        assertEquals(listOf("כאן 11"), picked.map { it.name })
    }

    @Test
    fun `a card shows what is on now and what follows`() {
        val item = saved("a", programme("before", now - 2 * hour, now), programme("on", now, now + hour), programme("after", now + hour, now + 2 * hour))
        val entry = LiveNowStore.entriesAt(listOf(item), now).single()
        assertEquals("on", entry.now?.title)
        assertEquals("after", entry.next?.title)
        val later = LiveNowStore.entriesAt(listOf(item), now + 5 * hour).single()
        assertNull(later.now)
        assertNull(later.next)
    }

    @Test
    fun `the row asks for new programmes when they ran out or are old`() {
        val fresh = saved("a", programme("on", now, now + 3 * hour))
        val over = saved("b", programme("over", now - hour, now))
        val noGuide = saved("c")
        assertFalse(LiveNowStore.isStale(now - hour, listOf(fresh, over, noGuide), now))
        assertFalse(LiveNowStore.isStale(now - hour, listOf(noGuide), now))
        assertTrue(LiveNowStore.isStale(now - hour, listOf(over, noGuide), now))
        assertTrue(LiveNowStore.isStale(now - 13 * hour, listOf(fresh), now))
        // A clock set back: the saved time is ahead of now.
        assertTrue(LiveNowStore.isStale(now + hour, listOf(fresh), now))
    }

    @Test
    fun `what is written is read back`() {
        val items = listOf(
            LiveNowSaved(
                channel("קשת 12").copy(logoUrl = "http://logo/12.png", headers = mapOf("Referer" to "http://site/")),
                listOf(programme("חדשות", now, now + hour).copy(description = "מהדורה")),
                canPreview = false,
            ),
        )
        val (at, read) = LiveNowStore.parse(LiveNowStore.write(now, items))
        assertEquals(now, at)
        val item = read.single()
        assertFalse(item.canPreview)
        assertEquals("קשת 12", item.channel.name)
        assertEquals("http://logo/12.png", item.channel.logoUrl)
        assertEquals(mapOf("Referer" to "http://site/"), item.channel.headers)
        assertEquals("חדשות", item.programmes.single().title)
        assertEquals("מהדורה", item.programmes.single().description)
        assertEquals(now + hour, item.programmes.single().stopEpochMs)
    }
}
