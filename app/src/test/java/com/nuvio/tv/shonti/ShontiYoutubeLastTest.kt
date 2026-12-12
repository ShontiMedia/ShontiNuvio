package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiYoutubeLastTest {
    private fun video(name: String, addon: String = "Shonti Debrid") = Stream(
        name = name, title = name, description = null, url = "https://x/$name.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private fun yt(name: String, addon: String = "Shonti-Heb-Data") = Stream(
        name = name, title = name, description = null, url = null, ytId = "rnxMlUFLEu8",
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private fun ytLink(addon: String = "Shonti-Heb-Data") = Stream(
        name = "YouTube app", title = null, description = null, url = null, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = "https://www.youtube.com/watch?v=rnxMlUFLEu8",
        behaviorHints = null, addonName = addon, addonLogo = null,
    )

    @Test fun recognisesYoutube() {
        assertTrue(ShontiYoutubeLast.isYoutube(yt("a")))
        assertTrue(ShontiYoutubeLast.isYoutube(ytLink()))
        assertFalse(ShontiYoutubeLast.isYoutube(video("a")))
    }

    @Test fun dataGroupWithOnlyYoutubeGoesLast() {
        val data = AddonStreams("Shonti-Heb-Data", null, listOf(yt("y1"), ytLink()))
        val debrid = AddonStreams("Shonti Debrid", null, listOf(video("a")))
        val tv = AddonStreams("Shonti-TV", null, listOf(video("b", "Shonti-TV")))
        val out = ShontiYoutubeLast.pinLast(listOf(data, debrid, tv))
        assertEquals(listOf("Shonti Debrid", "Shonti-TV", "Shonti-Heb-Data"), out.map { it.addonName })
    }

    @Test fun youtubeLastInsideMixedGroup() {
        val g = AddonStreams("Shonti Free", null, listOf(yt("y1", "Shonti Free"), video("a", "Shonti Free"), video("b", "Shonti Free")))
        val out = ShontiYoutubeLast.pinLast(listOf(g))
        assertEquals(listOf("a", "b", "y1"), out[0].streams.map { it.name })
    }

    @Test fun onlyYoutubeOrNothingToDoStaysAsIs() {
        val only = listOf(AddonStreams("Shonti-Heb-Data", null, listOf(yt("y1"))))
        assertSame(only, ShontiYoutubeLast.pinLast(only))
        val none = listOf(AddonStreams("Shonti Debrid", null, listOf(video("a"))), AddonStreams("Shonti-Heb-Data", null, listOf(yt("y"))))
        assertSame(none, ShontiYoutubeLast.pinLast(none))
    }
}
