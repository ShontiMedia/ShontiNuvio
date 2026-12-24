package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals

class LiveTvPortalLinkTest {

    @Test
    fun playerPrefixesAreNotPartOfTheLink() {
        val link = "http://portal.example.com:8080/live/5?play_token=abc"
        listOf(link, "ffmpeg $link", "auto  $link", "ffrt2 $link", "'ffmpeg' $link", "\"ffmpeg\" $link", "  ffmpeg\t$link ")
            .forEach { assertEquals(link, it.playableUrl(), it) }
    }

    @Test
    fun anEmptyAnswerHasNoLink() {
        assertEquals("", "  ".playableUrl())
    }
}
