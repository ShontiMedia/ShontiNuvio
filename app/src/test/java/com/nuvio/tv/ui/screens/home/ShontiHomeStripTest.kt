package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.livetv.sports.FollowedTeam
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsFollows
import com.nuvio.tv.livetv.sports.SportsLive
import com.nuvio.tv.livetv.sports.TeamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ShontiHomeStripTest {
    private val hour = 3_600_000L
    /** Today at 18:00, local time. */
    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 24, 18, 0, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val follows = SportsFollows(teams = listOf(FollowedTeam("il", "1", "Maccabi Haifa", "MHA", null, null)))

    private fun side(id: String, score: String?, home: Boolean) =
        Side(TeamInfo("il", id, "Team $id", "Team $id", "T$id", null, null, null, null), score, null, winner = false, home = home)

    private fun game(id: String, state: GameState, start: Long, team: String = "1", score: String? = "1") = SportsEvent(
        id = id, leagueId = "il", startMs = start, hasTime = true, state = state, title = id, subtitle = null, status = null,
        away = side("9", score, false), home = side(team, score, true),
    )

    private fun pick(vararg games: SportsEvent, dismissed: List<String> = emptyList(), hideScores: Boolean = false) =
        pickHomeGames(games.toList(), follows, dismissed, hideScores, now).map { it.id }

    @Test fun liveGamesOfFollowedTeamsComeFirst() {
        assertEquals(
            listOf("b", "a"),
            pick(
                game("a", GameState.LIVE, now - 2 * hour), game("b", GameState.LIVE, now - hour),
                game("other", GameState.LIVE, now - hour, team = "2"), game("done", GameState.POST, now - 5 * hour),
            ),
        )
    }

    @Test fun aLiveScoreSavedYesterdayIsNotShown() {
        assertEquals(emptyList<String>(), pick(game("stale", GameState.LIVE, now - 26 * hour)))
    }

    @Test fun lastResultThenTonightsGame() {
        val result = game("result", GameState.POST, now - 20 * hour)
        val late = game("late", GameState.PRE, now + 5 * hour, score = null)
        assertEquals(listOf("result"), pick(result, late))
        assertEquals(listOf("late"), pick(result, late, dismissed = listOf(ShontiHomeCard.dismissKey(result))))
        assertEquals(listOf("soon"), pick(result, game("soon", GameState.PRE, now + 2 * hour, score = null)))
    }

    @Test fun oldResultsAndFarGamesAreNotShown() {
        assertEquals(
            emptyList<String>(),
            pick(game("old", GameState.POST, now - 50 * hour), game("tomorrow", GameState.PRE, now + 20 * hour, score = null)),
        )
    }

    @Test fun hiddenScoresLeaveOnlyUpcomingGames() {
        assertEquals(
            listOf("soon"),
            pick(game("live", GameState.LIVE, now - hour), game("soon", GameState.PRE, now + hour, score = null), hideScores = true),
        )
    }

    @Test fun noAlertForTheWatchedGameOrOneOnHomesCard() {
        val onChannel = mapOf("ch1" to game("a", GameState.LIVE, now))
        assertTrue(SportsLive.silenced("a", listOf("ch1"), onChannel, emptySet()))
        assertTrue(SportsLive.silenced("b", emptyList(), onChannel, setOf("b")))
        assertFalse(SportsLive.silenced("a", listOf("ch2"), onChannel, emptySet()))
        assertFalse(SportsLive.silenced("a", emptyList(), onChannel, emptySet()))
    }

    @Test fun weatherReading() {
        val r = ShontiHomeWeather.parse("""{"current":{"temperature_2m":-0.6,"weather_code":0,"is_day":0}}""")!!
        assertEquals(-1, r.degrees)
        assertEquals(ShontiHomeWeather.Kind.NIGHT, r.kind)
        assertNull(ShontiHomeWeather.parse("""{"error":true}"""))
        assertEquals(ShontiHomeWeather.Kind.RAIN, ShontiHomeWeather.kindOf(63, true))
        assertEquals(ShontiHomeWeather.Kind.CLOUD, ShontiHomeWeather.kindOf(45, true))
        assertEquals(ShontiHomeWeather.Kind.STORM, ShontiHomeWeather.kindOf(95, true))
    }
}
