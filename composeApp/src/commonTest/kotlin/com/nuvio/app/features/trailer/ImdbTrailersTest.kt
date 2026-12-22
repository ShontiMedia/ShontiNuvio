package com.nuvio.app.features.trailer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImdbTrailersTest {
    private fun answer(vararg urls: String) =
        """{"data":{"title":{"latestTrailer":{"id":"vi1","playbackURLs":[${urls.joinToString(",")}]}}}}"""

    private fun item(definition: String, type: String, url: String) =
        """{"videoDefinition":"$definition","videoMimeType":"$type","url":"$url"}"""

    @Test
    fun picksTheBestMp4() {
        val best = ImdbTrailers.bestUrl(
            answer(
                item("DEF_AUTO", "M3U8", "https://v/a.m3u8"),
                item("DEF_SD", "MP4", "https://v/sd.mp4"),
                item("DEF_1080p", "MP4", "https://v/1080.mp4"),
                item("DEF_720p", "MP4", "https://v/720.mp4"),
            ),
        )
        assertEquals("https://v/1080.mp4", best)
    }

    @Test
    fun fallsBackToHls() {
        assertEquals("https://v/a.m3u8", ImdbTrailers.bestUrl(answer(item("DEF_AUTO", "M3U8", "https://v/a.m3u8"))))
    }

    @Test
    fun noTrailerIsNull() {
        assertNull(ImdbTrailers.bestUrl("""{"data":{"title":{"latestTrailer":null}}}"""))
        assertNull(ImdbTrailers.bestUrl("""{"data":{"title":null}}"""))
    }
}
