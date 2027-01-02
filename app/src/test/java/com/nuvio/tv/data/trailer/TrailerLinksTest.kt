package com.nuvio.tv.data.trailer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerLinksTest {
    private val now = 1_800_000_000_000L
    private fun epoch(minutesFromNow: Long) = now / 1000 + minutesFromNow * 60

    @Test
    fun `file address is usable until shortly before its expiry`() {
        assertTrue(TrailerLinks.isUsable("https://r1.googlevideo.com/videoplayback?expire=${epoch(60)}&itag=137", now))
        assertFalse(TrailerLinks.isUsable("https://r1.googlevideo.com/videoplayback?itag=137&expire=${epoch(5)}", now))
        assertFalse(TrailerLinks.isUsable("https://r1.googlevideo.com/videoplayback?expire=${epoch(-60)}", now))
    }

    @Test
    fun `playlist address carries its expiry in the path`() {
        assertTrue(TrailerLinks.isUsable("https://manifest.googlevideo.com/api/expire/${epoch(60)}/ei/x/index.m3u8", now))
        assertFalse(TrailerLinks.isUsable("https://manifest.googlevideo.com/api/expire/${epoch(-1)}/ei/x/index.m3u8", now))
    }

    @Test
    fun `address without an expiry stays usable until it is refused`() {
        val url = "https://example.test/trailer.mp4"
        assertTrue(TrailerLinks.isUsable(url, now))
        TrailerLinks.markRejected(url)
        assertFalse(TrailerLinks.isUsable(url, now))
    }
}
