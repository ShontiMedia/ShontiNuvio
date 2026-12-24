package com.nuvio.tv.ui.reshaped.livetv

import com.nuvio.tv.reshaped.livetv.LiveTvChannel
import com.nuvio.tv.reshaped.livetv.LiveTvCustomList
import com.nuvio.tv.reshaped.livetv.LiveTvProgramme
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTvSearchTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val kan = LiveTvChannel(id = "1", name = "Kan 11", streamUrl = "http://s/1", group = "IL", guideKey = "kan")
    private val news = LiveTvChannel(id = "2", name = "News 12", streamUrl = "http://s/2", group = "IL", guideKey = "news")
    private val sport = LiveTvChannel(id = "3", name = "Sport 5", streamUrl = "http://s/3", group = "Sport", guideKey = "sport")
    private val channels = listOf(kan, news, sport)

    private fun programme(title: String, startHours: Int, hours: Int = 1) =
        LiveTvProgramme(title, now + startHours * hour, now + (startHours + hours) * hour)

    private val schedule = mapOf(
        kan.guideKey to listOf(programme("Evening News", 2), programme("ארץ נהדרת", 5)),
        sport.guideKey to listOf(programme("News Replay", -3), programme("Derby", 0), programme("News Special", 30)),
    )

    private fun search(query: String, key: String = FILTER_ALL, hidden: Set<String> = emptySet(), lists: List<LiveTvCustomList> = emptyList()) =
        filterChannels(channels, setOf(sport.streamUrl), hidden, emptySet(), key, query, lists, schedule, now).map { it.name }

    @Test
    fun `channel names come first, then programmes on by this time tomorrow`() {
        // Sport 5 had news earlier and has it again only after a day: not found.
        assertEquals(listOf("News 12", "Kan 11"), search("news"))
        assertEquals(listOf("Sport 5"), search("derby"))
        assertEquals(listOf("Kan 11"), search(" נהדרת "))
    }

    @Test
    fun `a programme is searched only in the category shown`() {
        assertEquals(emptyList<String>(), search("evening", key = FILTER_FAVORITES))
        assertEquals(emptyList<String>(), search("evening", hidden = setOf("IL")))
        val list = LiveTvCustomList(id = "l", name = "Mine", urls = listOf(kan.streamUrl))
        assertEquals(listOf("Kan 11"), search("evening", key = FILTER_LIST_PREFIX + "l", lists = listOf(list)))
    }

    @Test
    fun `no search and one letter do not look through the guide`() {
        assertEquals(channels.map { it.name }, search(""))
        assertEquals(listOf("News 12"), search("w"))
    }
}
