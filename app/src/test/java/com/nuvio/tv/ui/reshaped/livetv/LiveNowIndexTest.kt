package com.nuvio.tv.ui.reshaped.livetv

import com.nuvio.tv.reshaped.livetv.LiveNowEntry
import com.nuvio.tv.reshaped.livetv.LiveTvChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveNowIndexTest {

    private fun entry(url: String) = LiveNowEntry(
        channel = LiveTvChannel(id = url, name = url, streamUrl = url, logoUrl = null, group = "", guideKey = url, headers = emptyMap()),
        now = null,
        next = null,
        canPreview = true,
    )

    @Test
    fun `a channel that moved to the front is found there`() {
        assertEquals(0, liveNowIndexOf(listOf("c", "a", "b").map(::entry), "c", fallbackIndex = 2))
    }

    @Test
    fun `a channel that left the row leaves its old place, inside the row`() {
        val entries = listOf("a", "b").map(::entry)
        assertEquals(1, liveNowIndexOf(entries, "gone", fallbackIndex = 1))
        assertEquals(1, liveNowIndexOf(entries, "gone", fallbackIndex = 7))
        assertEquals(0, liveNowIndexOf(entries, null, fallbackIndex = -1))
    }
}
