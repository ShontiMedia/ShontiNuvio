package com.nuvio.tv.livetv.sports

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Sports365FeedTest {
    private fun game(
        group: Int, text: String, short: String = text, clock: String = "", sport: Int = 1,
        home: String = "2.0", away: String = "1.0",
    ) = JSONObject(
        """{"id":4739254,"sportId":$sport,"startTime":"2026-12-18T12:00:00+00:00","statusGroup":$group,"statusText":"$text",
        "shortStatusText":"$short","gameTimeDisplay":"$clock","roundNum":15,
        "homeCompetitor":{"id":614,"name":"Hapoel Jerusalem","symbolicName":"HJE","score":$home,"isWinner":true,"imageVersion":9,"color":"#FF0000"},
        "awayCompetitor":{"id":571,"name":"Hapoel Petah Tikva","symbolicName":"HPT","score":$away,"isWinner":false}}""",
    )

    private fun JSONObject.type() = getJSONObject("status").getJSONObject("type")
    private fun JSONObject.team(i: Int) = getJSONArray("competitions").getJSONObject(0).getJSONArray("competitors").getJSONObject(i)

    @Test fun finishedFootball() {
        val ev = Sports365Feed.event(game(4, "Ended"))!!
        assertEquals("365-4739254", ev.getString("id"))
        assertEquals("2026-12-18T12:00:00Z", ev.getString("date"))
        assertEquals("post", ev.type().getString("state"))
        assertEquals("FT", ev.type().getString("shortDetail"))
        assertEquals("home", ev.team(0).getString("homeAway"))
        assertEquals("2", ev.team(0).getString("score"))
        assertTrue(ev.team(0).getBoolean("winner"))
        assertEquals("FF0000", ev.team(0).getJSONObject("team").getString("color"))
        assertFalse(ev.team(1).getBoolean("winner"))
    }

    @Test fun liveFootballShowsTheMinuteOrHalfTime() {
        assertEquals("67'", Sports365Feed.event(game(3, "2nd Half", "2nd", "67'"))!!.type().getString("shortDetail"))
        assertEquals("HT", Sports365Feed.event(game(3, "Halftime", "HT", "45'"))!!.type().getString("shortDetail"))
    }

    @Test fun liveBasketballShowsQuarterAndClock() {
        val ev = Sports365Feed.event(game(3, "3rd Quarter", "Q3", "04:12", sport = 2, home = "61.0", away = "58.0"))!!
        assertEquals("in", ev.type().getString("state"))
        assertEquals("Q3 · 04:12", ev.type().getString("shortDetail"))
        assertEquals("61", ev.team(0).getString("score"))
    }

    @Test fun upcomingAndCancelledGamesHaveNoScore() {
        val upcoming = Sports365Feed.event(game(2, "Scheduled", home = "-1.0", away = "-1.0"))!!
        assertEquals("pre", upcoming.type().getString("state"))
        assertEquals("", upcoming.team(0).getString("score"))
        val cancelled = Sports365Feed.event(game(4, "Cancelled"))!!
        assertEquals("pre", cancelled.type().getString("state"))
        assertEquals("STATUS_POSTPONED", cancelled.type().getString("name"))
    }

    @Test fun aGameWithoutTeamsIsDropped() {
        assertNull(Sports365Feed.event(game(2, "Scheduled").apply { remove("awayCompetitor") }))
    }
}
