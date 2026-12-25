package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsHebrewStatusTest {
    @Test fun thePartOfTheGameIsNamedAsItsSportCallsIt() {
        assertEquals("רבע 1 · 4:12", SportsHebrew.status("1st · 4:12", Sport.BASKETBALL))
        assertEquals("רבע 3 · 04:12", SportsHebrew.status("Q3 · 04:12", Sport.BASKETBALL))
        assertEquals("שליש 2 · 11:05", SportsHebrew.status("2nd · 11:05", Sport.HOCKEY))
        assertEquals("סוף רבע 1", SportsHebrew.status("End of 1st", Sport.BASKETBALL))
        assertEquals("הארכה · 2:30", SportsHebrew.status("OT · 2:30", Sport.BASKETBALL))
        assertEquals("רבע 3 · 6:06", SportsHebrew.status("3rd · 6:06", Sport.AMERICAN_FOOTBALL))
        assertEquals("12", SportsHebrew.status("12", Sport.CRICKET))
        assertEquals("67'", SportsHebrew.status("67'", Sport.FOOTBALL))
    }
}
