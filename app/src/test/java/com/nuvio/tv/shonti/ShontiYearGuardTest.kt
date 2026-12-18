package com.nuvio.tv.shonti

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class ShontiYearGuardTest {
    private val others = listOf(
        "Spider-Man Brand New Day (2026) BluRay REMUX 2160p",
        "Spider-Man.Brand.New.Day.2026.1080p.WEB-DL",
        "Spider-Man Brand New Day (2026) WEB-DL DV",
    )

    @Test
    fun otherFilmOfTheSameNameIsCaught() {
        val expected = ShontiYearGuard.expectedYear(others)
        assertEquals(2026, expected)
        assertTrue(ShontiYearGuard.isOtherFilm("ספיידרמן ממד העכביש 2018 מדובב.mp4 MediaBox 2.52GB 23/12/2023", expected))
        assertFalse(ShontiYearGuard.isOtherFilm("ספיידרמן יום חדש 2026 מדובב 1080p", expected))
        assertFalse(ShontiYearGuard.isOtherFilm("ספיידרמן מדובב 1080p 15/02/2025", expected)) // only an upload date
    }

    @Test
    fun noClearYearKeepsTheDub() {
        assertNull(ShontiYearGuard.expectedYear(listOf("Show S01E01 1080p")))
        assertFalse(ShontiYearGuard.isOtherFilm("x 2018 מדובב", null))
        assertEquals(setOf(1999), ShontiYearGuard.yearsIn("Toy.Story.2.1999.1080p.BRrip.x264 1.3GB 15/02/2025"))
    }
}
