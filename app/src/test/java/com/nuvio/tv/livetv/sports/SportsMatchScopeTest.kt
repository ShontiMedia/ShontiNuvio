package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchScopeTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun side(id: String, league: String) = Side(TeamInfo(league, id, id, id, id.take(3), null, null, null, null), null, null, false, true)

    private fun game(id: String, league: String = "nhl", state: GameState = GameState.PRE, startMs: Long = now + hour) = SportsEvent(
        id = id, leagueId = league, title = id, subtitle = null, startMs = startMs, hasTime = true, state = state, status = null,
        away = side("away-$id", league), home = side("home-$id", league),
    )

    private fun needed(games: List<SportsEvent>, follows: SportsFollows, pinned: Set<String> = emptySet(), settings: SportsSettings = SportsSettings()) =
        SportsMatchScope.neededGames(games, settings, follows, pinned, now)

    @Test fun `nothing followed needs nothing`() {
        assertEquals(emptySet<String>(), needed(listOf(game("a"), game("b")), SportsFollows()))
    }

    @Test fun `teams, leagues, reminders, alerts and pinned games are needed`() {
        val games = listOf("team", "reminder", "alert", "pinned", "other").map { game(it) } + game("league", league = "nba")
        val follows = SportsFollows(
            teams = listOf(FollowedTeam("nhl", "home-team", "T", "T", null, null)), leagues = setOf("nba"),
            reminders = listOf(SportsReminder("reminder", "", now)), alertGames = listOf(GameAlertPick("alert", "nhl", now)),
        )
        assertEquals(setOf("team", "reminder", "alert", "pinned", "league"), needed(games, follows, setOf("pinned")))
    }

    @Test fun `finished, far off and hidden games are not`() {
        val games = listOf(game("done", state = GameState.POST), game("far", startMs = now + 30 * 24 * hour), game("hidden", league = "nba"))
        val follows = SportsFollows(leagues = setOf("nhl", "nba"))
        assertEquals(emptySet<String>(), needed(games, follows, settings = SportsSettings(hiddenLeagues = setOf("nba"))))
    }

    @Test fun `the guide's own sports are read only when followed`() {
        val guideOnly = SportsCatalog.all.filter { it.guideOnly }
        assertFalse(SportsMatchScope.needsGuideListings(SportsFollows(leagues = setOf("nhl")), guideOnly))
        assertTrue(SportsMatchScope.needsGuideListings(SportsFollows(words = listOf("Luke Littler")), guideOnly))
        assertTrue(SportsMatchScope.needsGuideListings(SportsFollows(pins = listOf(guideOnly.first().id)), guideOnly))
    }

    private fun match(key: String) = ChannelMatch(
        LiveChannel(key = key, sourceId = "s", sourceName = "s", name = key, tvgId = null, tvgName = null, logo = null,
            groupId = "g", group = "g", number = 1, url = "http://localhost/$key"), 100, "Guide", null, null, false,
    )

    @Test fun `a partial search keeps the other games' channels`() {
        val before = mapOf("mine" to listOf(match("old")), "mineGone" to listOf(match("old")),
            "other" to listOf(match("kept"), match("removed")), "offSchedule" to listOf(match("kept")))
        val merged = SportsMatchScope.merge(before, mapOf("mine" to listOf(match("new"))), setOf("mine", "mineGone"),
            setOf("mine", "mineGone", "other")) { it != "removed" }
        assertEquals(mapOf("mine" to listOf("new"), "other" to listOf("kept")), merged.mapValues { (_, l) -> l.map { it.channel.key } })
    }
}
