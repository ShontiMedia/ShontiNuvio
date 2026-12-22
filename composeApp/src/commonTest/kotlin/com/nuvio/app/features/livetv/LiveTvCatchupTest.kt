package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json

class LiveTvCatchupTest {
    // 2026-12-20 18:30:00 UTC
    private val start = 1_797_791_400_000L
    private val hour = 60L * 60L * 1000L
    private val day = 24 * hour
    private val now = start + 2 * day

    private fun program(startMillis: Long, title: String = "Show") = LiveTvEpgProgram(title, startMillis, startMillis + hour)

    private fun link(
        url: String,
        catchup: LiveTvCatchup,
        zone: TimeZone = TimeZone.UTC,
        panel: Boolean = false,
        hls: Boolean = false,
    ) = LiveTvCatchupLinks.link(url, catchup, start, start + hour, now, zone, panel, hls)

    @Test
    fun readsCatchupFromAnM3uChannel() {
        val channel = parseM3uPlaylist(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="a" catchup="default" catchup-days="7" catchup-source="http://h/a?s={utc}&e={utcend}",A
            http://h/a.m3u8
            """.trimIndent(),
        ).single()
        assertEquals(LiveTvCatchup(LiveTvCatchup.Kind.Default, 7, "http://h/a?s={utc}&e={utcend}"), channel.catchup)
    }

    @Test
    fun headerCatchupAppliesToEveryChannelAndAChannelCanOptOut() {
        val channels = parseM3uPlaylist(
            """
            #EXTM3U catchup="shift" catchup-days="3"
            #EXTINF:-1,A
            http://h/a.m3u8
            #EXTINF:-1 catchup="none",B
            http://h/b.m3u8
            """.trimIndent(),
        )
        assertEquals(LiveTvCatchup(LiveTvCatchup.Kind.Shift, 3), channels[0].catchup)
        assertNull(channels[1].catchup)
    }

    @Test
    fun aGuideTimeShiftIsNotCatchup() {
        val channel = parseM3uPlaylist("#EXTM3U\n#EXTINF:-1 tvg-timeshift=\"2\",A\nhttp://h/a.m3u8").single()
        assertNull(channel.catchup)
    }

    @Test
    fun readsAnXtreamArchive() {
        assertEquals(LiveTvCatchup(LiveTvCatchup.Kind.Xtream, 7), xtreamCatchup("1", "7"))
        assertEquals(1, xtreamCatchup("true", null)?.days)
        assertNull(xtreamCatchup("0", "7"))
        assertNull(xtreamCatchup(null, null))
    }

    @Test
    fun xtreamLinkIsInThePanelsTimeZone() {
        val live = "http://host:8080/live/user/p%40ss/42.ts"
        val catchup = LiveTvCatchup(LiveTvCatchup.Kind.Xtream, 7)
        assertEquals("http://host:8080/timeshift/user/p%40ss/60/2026-12-20:18-30/42.ts", link(live, catchup))
        assertEquals(
            "http://host:8080/timeshift/user/p%40ss/60/2026-12-20:20-30/42.m3u8",
            link(live, catchup, TimeZone.of("Asia/Jerusalem"), hls = true),
        )
        assertEquals("p@ss", LiveTvCatchupLinks.xtreamLink(live)?.password)
    }

    @Test
    fun shiftUsesThePanelFormOnlyOnAPanel() {
        val catchup = LiveTvCatchup(LiveTvCatchup.Kind.Shift, 7)
        val s = start / 1000
        assertEquals("http://h/a.m3u8?utc=$s&lutc=${now / 1000}", link("http://h/a.m3u8", catchup))
        assertEquals("http://h/a.m3u8?t=1&utc=$s&lutc=${now / 1000}", link("http://h/a.m3u8?t=1", catchup))
        assertTrue(assertNotNull(link("http://h/live/u/p/1.ts", catchup, panel = true)).startsWith("http://h/timeshift/u/p/60/"))
    }

    @Test
    fun flussonicLinks() {
        val catchup = LiveTvCatchup(LiveTvCatchup.Kind.Flussonic, 7)
        val s = start / 1000
        assertEquals("http://h/ch/index-$s-3600.m3u8?token=x", link("http://h/ch/index.m3u8?token=x", catchup))
        assertEquals("http://h/ch/timeshift_abs-$s.ts", link("http://h/ch/mpegts", catchup))
    }

    @Test
    fun fillsTemplates() {
        val s = start / 1000
        val e = s + 3600
        val n = now / 1000
        fun fill(template: String) = LiveTvCatchupLinks.fill(template, s, e, n, TimeZone.UTC)
        assertEquals("?s=$s&e=$e&n=$n&d=3600", fill("?s=\${start}&e={utcend}&n={lutc}&d={duration}"))
        assertEquals("60", fill("{duration:60}"))
        assertEquals("2026-12-20 18:30:00", fill("{utc:Y-m-d H:M:S}"))
        assertEquals("20261220183000", fill("{Y}{m}{d}{H}{M}{S}"))
    }

    @Test
    fun onlyWhatTheProviderKeepsCanBeReplayed() {
        val channel = LiveTvChannel("1", "A", "http://h/a", catchup = LiveTvCatchup(LiveTvCatchup.Kind.Shift, 2))
        assertTrue(channel.canReplay(program(now - day), now))
        assertFalse(channel.canReplay(program(now - 3 * day), now))
        assertFalse(channel.canReplay(program(now + hour), now))
        assertFalse(channel.copy(catchup = null).canReplay(program(now - day), now))
    }

    @Test
    fun guideKeepsAWeekOnlyForCatchupChannels() {
        fun programme(channel: String) =
            """<programme channel="$channel" start="20261220183000 +0000" stop="20261220193000 +0000"><title>Old</title><desc>Text</desc></programme>""" +
                """<programme channel="$channel" start="20261222180000 +0000" stop="20261222190000 +0000"><title>New</title><desc>Text</desc></programme>"""
        val guide = parseXmltvGuide(
            xml = "<tv><channel id=\"a\"><display-name>A</display-name></channel><channel id=\"b\"><display-name>B</display-name></channel>" +
                programme("a") + programme("b") + "</tv>",
            windowStartMillis = now - 3 * hour,
            windowEndMillis = now + 48 * hour,
            nowMillis = now,
            archive = LiveTvEpgArchiveRequest(
                listOf(LiveTvChannel("1", "A", "http://h/a", epgId = "a", catchup = LiveTvCatchup(LiveTvCatchup.Kind.Shift, 7))),
            ),
        )
        assertEquals(listOf("Old", "New"), guide.programsByEpgKey["a"]?.map { it.title })
        assertNull(guide.programsByEpgKey["a"]?.first()?.description)
        assertEquals(listOf("New"), guide.programsByEpgKey["b"]?.map { it.title })
    }

    @Test
    fun daysTheNewGuideDroppedAreKept() {
        val channel = LiveTvChannel("1", "A", "http://h/a", catchup = LiveTvCatchup(LiveTvCatchup.Kind.Shift, 3))
        val merged = keepArchivedPrograms(
            channels = listOf(channel),
            fresh = mapOf("1" to listOf(program(now - hour, "today"))),
            previous = mapOf("1" to listOf(program(now - 5 * day, "expired"), program(now - 2 * day, "kept"), program(now - hour, "today"))),
            nowMillis = now,
        )
        assertEquals(listOf("kept", "today"), merged["1"]?.map { it.title })
    }

    @Test
    fun readsThePanelsPastListing() {
        val json = """{"epg_listings":[
            {"title":"SGVsbG8=","start_timestamp":"${start / 1000}","stop_timestamp":"${start / 1000 + 3600}"},
            {"title":"News","start_timestamp":${start / 1000 + 3600},"stop_timestamp":${start / 1000 + 7200}},
            {"title":"RnV0dXJl","start_timestamp":"${now / 1000}","stop_timestamp":"${now / 1000 + 3600}"}]}"""
        val programs = parseXtreamPastPrograms(Json.parseToJsonElement(json), now - 7 * day, now)
        assertEquals(listOf("Hello", "News"), programs.map { it.title })
    }
}
