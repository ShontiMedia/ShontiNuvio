package com.nuvio.tv.shonti.music

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class PodcastFeedTest {
    private val show = PodcastShow(id = "7", title = "ההסכת", artworkUrl = "https://a/show.jpg")

    private fun feed(vararg items: String) = "<rss><channel><title>ההסכת</title><itunes:image href=\"https://a/x.jpg\"/>${items.joinToString("")}</channel></rss>"

    private fun item(title: String, date: String, guid: String = title, more: String = "") =
        "<item><title>$title</title><guid isPermaLink=\"false\">$guid</guid><pubDate>$date</pubDate>" +
            "<enclosure url=\"https://h/$guid.mp3?a=1&amp;b=2\" length=\"5\" type=\"audio/mpeg\"/>$more</item>"

    @Test fun readsAnEpisode() {
        val e = PodcastFeed.parse(
            feed(
                "<item>\n<itunes:title>אחר</itunes:title><title><![CDATA[פרק 1 & \"חדש\"]]></title><itunes:duration>01:02:03</itunes:duration>" +
                    "<description>&lt;p&gt;שלום&amp;nbsp;לכם&lt;/p&gt;  עוד</description><pubDate>Wed, 30 Dec 2026 03:00:00 +0200</pubDate>" +
                    "<enclosure type='audio/mpeg' url='https://h/1.mp3?a=1&amp;b=2'/><guid>g1</guid><itunes:image href=\"https://a/1.jpg\"/></item>",
            ),
            show,
        ).single()
        assertEquals("פרק 1 & \"חדש\"", e.track.title)
        assertEquals("g1", e.track.id)
        assertEquals("https://h/1.mp3?a=1&b=2", e.track.streamUrl)
        assertEquals("https://a/1.jpg", e.track.artworkUrl)
        assertEquals(3723, e.track.durationSec)
        assertEquals("שלום לכם עוד", e.summary)
        assertEquals("ההסכת", e.track.artist)
        assertEquals("7", e.track.albumId)
        assertTrue(e.track.isPodcast)
        assertEquals(1_798_592_400_000L, e.publishedMs)
    }

    @Test fun newestFirstAndOnlyEpisodesWithSound() {
        val list = PodcastFeed.parse(
            feed(
                item("a", "Tue, 29 Dec 2026 03:00:00 GMT"),
                item("c", "Thu, 31 Dec 2026 03:00:00 GMT"),
                "<item><title>בלי קול</title></item>",
                item("b", "Wed, 30 Dec 2026 03:00:00 GMT"),
                item("b", "Wed, 30 Dec 2026 03:00:00 GMT"),
            ),
            show,
        )
        assertEquals(listOf("c", "b", "a"), list.map { it.track.title })
        assertEquals("https://a/show.jpg", list[0].track.artworkUrl)
    }

    @Test fun aFeedCutInTheMiddleKeepsWhatCameBefore() {
        val whole = feed(item("a", ""), item("b", ""))
        assertEquals(listOf("a"), PodcastFeed.parse(whole.substring(0, whole.length - 60), show).map { it.track.title })
        assertEquals(emptyList<PodcastEpisode>(), PodcastFeed.parse("<html>nothing here</html>", show))
        assertEquals(emptyList<PodcastEpisode>(), PodcastFeed.parse("<rss><item", show))
    }

    @Test fun lengths() {
        assertEquals(3723, PodcastFeed.durationSec("3723"))
        assertEquals(3490, PodcastFeed.durationSec("58:10"))
        assertEquals(0, PodcastFeed.durationSec("unknown"))
    }

    @Test fun dates() {
        assertEquals(0L, PodcastFeed.dateMs("Thu, 1 Jan 1970 00:00:00 +0000"))
        assertEquals(PodcastFeed.dateMs("Thu, 31 Dec 2026 12:00:00 GMT"), PodcastFeed.dateMs("31 December 2026 07:00 EST"))
        assertEquals(0L, PodcastFeed.dateMs("yesterday"))
        for (day in listOf("29 Feb 2024", "1 Mar 2025", "31 Dec 2026", "1 Jan 2027")) {
            val (d, _, y) = day.split(' ')
            val text = PodcastFeed.day(PodcastFeed.dateMs("$day 12:00:00 GMT"))
            assertTrue(text.startsWith("$d.") && text.endsWith(".$y"))
        }
        assertEquals("29.2.2024", PodcastFeed.day(PodcastFeed.dateMs("29 Feb 2024 23:59:59 GMT")))
        assertEquals("", PodcastFeed.day(0))
    }

    @Test fun theDirectory() {
        val chart = PodcastDirectory.parseChart(
            """{"feed":{"results":[{"artistName":"N12","id":"1","name":"אחד ביום","artworkUrl100":"https://i/100x100bb.png"},{"id":"2"}]}}""",
        )
        assertEquals(listOf(PodcastShow("1", "אחד ביום", "N12", "https://i/600x600bb.png")), chart)
        val found = PodcastDirectory.parseShows(
            """{"resultCount":2,"results":[{"collectionId":1553686409,"collectionName":"אחד ביום","artistName":"N12","feedUrl":"https://f"},{"collectionId":5,"collectionName":"בלי פיד"}]}""",
        )
        assertEquals(listOf(PodcastShow("1553686409", "אחד ביום", "N12", null, "https://f")), found)
    }

    @Test fun whatIsLeft() {
        val track = MusicTrack("g", PODCASTS, "t", "a")
        assertNull(leftText(PodcastHeard(track, 10, 60_000, done = true)))
        assertNull(leftText(PodcastHeard(track, 10)))
        assertTrue(leftText(PodcastHeard(track, 600_000, 1_320_000))!!.contains("12"))
        assertEquals(listOf("1×", "1.5×"), listOf(speedText(1f), speedText(1.5f)))
    }
}
