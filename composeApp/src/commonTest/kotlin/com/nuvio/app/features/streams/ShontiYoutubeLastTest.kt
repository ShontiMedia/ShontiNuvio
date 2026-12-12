package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ShontiYoutubeLastTest {
    private fun video(name: String, addon: String = "Shonti Debrid") =
        StreamItem(name = name, url = "https://x/$name.mkv", addonName = addon, addonId = addon)

    private fun yt(name: String, addon: String = "Shonti-Heb-Data") =
        StreamItem(name = name, ytId = "rnxMlUFLEu8", addonName = addon, addonId = addon)

    @Test
    fun `data group with only youtube goes after every other addon`() {
        val groups = listOf(
            AddonStreamGroup("Shonti-Heb-Data", "data", listOf(yt("y1"), yt("y2"))),
            AddonStreamGroup("Shonti Debrid", "debrid", listOf(video("a"))),
        )
        assertEquals(listOf("Shonti Debrid", "Shonti-Heb-Data"), ShontiYoutubeLast.pinLastGroups(groups).map { it.addonName })
        assertEquals(listOf("a", "y1", "y2"), StreamsUiState(groups = groups).allStreams.map { it.name })
    }

    @Test
    fun `youtube last in a sorted list and nothing to do keeps the same list`() {
        assertEquals(listOf("a", "y"), ShontiYoutubeLast.pinLast(listOf(yt("y"), video("a"))).map { it.name })
        val same = listOf(video("a"), yt("y"))
        assertSame(same, ShontiYoutubeLast.pinLast(same))
    }
}
