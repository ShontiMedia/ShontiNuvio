package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvGuideTest {
    private val hour = 3_600_000L
    // 2026-12-20 18:00:00 UTC
    private val now = 1_797_789_600_000L
    private val kan = LiveTvChannel(id = "1", name = "Kan 11", streamUrl = "http://s/1", epgId = "kan")
    private val news = LiveTvChannel(id = "2", name = "News 12", streamUrl = "http://s/2")
    private val sport = LiveTvChannel(id = "3", name = "Sport 5", streamUrl = "http://s/3")

    private fun program(title: String, startHours: Int, hours: Int = 1) =
        LiveTvEpgProgram(title, now + startHours * hour, now + (startHours + hours) * hour)

    private val guide = """
        <?xml version="1.0"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv generator-info-name="x">
        <channel id="kan"><display-name>Kan 11</display-name></channel>
        <programme channel="kan" start="20261220180000 +0000" stop="20261220190000 +0000"><title>One</title></programme>
        <programme channel="kan" start="20261220190000 +0000" stop="20261220200000 +0000"><title>Two</title></programme>
    """.trimIndent()

    @Test
    fun aGuideWithoutItsEndWasCutOff() {
        fun parse(xml: String) = parseXmltvGuide(xml, now - hour, now + 48 * hour)
        assertFalse(parse("$guide</tv>\n").isCutOff)
        val cut = parse(guide.substringBeforeLast("</programme>"))
        assertTrue(cut.isCutOff)
        assertEquals(listOf("One"), cut.programsByEpgKey["kan"]?.map { it.title })
        assertFalse(parse("<tv/>").isCutOff)
        assertFalse(parse("<html>error</html>").isCutOff)
    }

    @Test
    fun aCutOffGuideKeepsWhatReachesFurther() {
        val before = mapOf(
            kan.id to listOf(program("One", 0), program("Two", 1)),
            news.id to listOf(program("Old", -3)),
        )
        val loaded = mapOf(kan.id to listOf(program("One", 0)), sport.id to listOf(program("Derby", 0)))
        val kept = keepFullerPrograms(listOf(kan, news, sport), loaded, before, now)
        assertEquals(listOf("One", "Two"), kept[kan.id]?.map { it.title })
        assertEquals(listOf("Derby"), kept[sport.id]?.map { it.title })
        assertEquals(null, kept[news.id])
    }

    @Test
    fun aSearchFindsChannelsThenProgrammesByTomorrow() {
        val programs = mapOf(
            kan.id to listOf(program("Evening News", 2)),
            sport.id to listOf(program("News Replay", -3), program("News Special", 30)),
        )
        val ids = liveTvChannelIdsShowing(" news ", programs, now)
        assertEquals(setOf(kan.id), ids)
        assertEquals(emptySet(), liveTvChannelIdsShowing("n", programs, now))
        val found = filterLiveTvChannels(
            channels = listOf(kan, news, sport),
            favoriteChannelIds = emptySet(),
            recentChannelIds = emptyList(),
            filterMode = LiveTvChannelFilterMode.All,
            selectedCategoryName = null,
            searchQuery = "news",
            uncategorizedGroupName = "Other",
            programMatchIds = ids,
        )
        assertEquals(listOf("News 12", "Kan 11"), found.map { it.name })
    }
}
