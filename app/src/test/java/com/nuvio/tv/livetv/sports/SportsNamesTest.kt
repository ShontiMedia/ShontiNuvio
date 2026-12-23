package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsNamesTest {

    @Test
    fun `initials written with dots match the plain spelling`() {
        assertEquals(SportsCatalog.norm("NEC Nijmegen"), SportsCatalog.norm("N.E.C. Nijmegen"))
        assertEquals(SportsCatalog.norm("USA v Mexico"), SportsCatalog.norm("U.S.A v Mexico"))
        assertEquals("AZ - PSV", SportsCatalog.joinInitials("AZ - P.S.V"))
    }

    @Test
    fun `other dots stay as they are`() {
        for (text in listOf("St. Louis Blues", "A. Smith", "Sport 5.1", "vs. Leeds", "J.Smith")) {
            assertEquals(text, SportsCatalog.joinInitials(text))
        }
    }

    private fun side(name: String, location: String) = Side(
        TeamInfo("nhl", name, name, "$location $name", name.take(3), location, null, null, null), "1", null, false, true,
    )

    private val game = SportsEvent(
        id = "g", leagueId = "nhl", title = "Kings at Sharks", subtitle = null, startMs = 0L, hasTime = true, state = GameState.LIVE, status = null,
        away = side("Kings", "Los Angeles"), home = side("Sharks", "San Jose"),
    )

    @Test
    fun `a show that is something else is told from the game`() {
        assertFalse(SportsMatcher.couldBeGame(game, "Saturday Night Live"))
        assertTrue(SportsMatcher.couldBeGame(game, "NHL Hockey"))
        assertTrue(SportsMatcher.couldBeGame(game, "San Jose at home"))
        // English words can't rule out a Hebrew title.
        assertTrue(SportsMatcher.couldBeGame(game, "הוקי קרח: שארקס"))
    }
}
