package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Matching ideas taken from StreamGram's November 2026 search work (ported, not copied). */
class TelegramStreamGramLogicTest {
    private fun movie(file: String, caption: String = "", title: String, year: Int? = null) =
        TelegramSearchMatcher.score(file, caption, title, year = year, season = null, episode = null)

    private fun ep(file: String, caption: String = "", title: String, s: Int, e: Int) =
        TelegramSearchMatcher.score(file, caption, title, year = null, season = s, episode = e)

    @Test
    fun insertedPartNumberStillMatches() {
        assertTrue(movie("Mission.Impossible.7.Dead.Reckoning.2023.1080p.mkv", title = "Mission: Impossible Dead Reckoning", year = 2023) >= 55)
        // a release year is not a part number, and a dropped word is not a match
        assertEquals(0, movie("Mission.Impossible.Reckoning.2023.mkv", title = "Mission: Impossible Dead Reckoning"))
        assertTrue(TelegramSearchMatcher.matchesWithInsertedPart(" mission impossible 7 dead reckoning ", "mission impossible dead reckoning"))
        assertTrue(!TelegramSearchMatcher.matchesWithInsertedPart(" mission impossible 2023 dead reckoning ", "mission impossible dead reckoning"))
    }

    @Test
    fun apostrophesAndNiqqudAreIgnored() {
        assertTrue(ep("Greys.Anatomy.S21E03.1080p.mkv", title = "Grey's Anatomy", s = 21, e = 3) >= 55)
        assertTrue(ep("גיין הבתולה ע1 פ2.mp4", title = "ג'יין הבתולה", s = 1, e = 2) >= 55)
        assertTrue(ep("שׁטיסל ע2 פ4.mp4", title = "שטיסל", s = 2, e = 4) >= 55)
    }

    @Test
    fun plotSummaryDoesNotDecideTheMatch() {
        val caption = "הבריחה ע1 פ3\n1080p\nבפרק הקודם: ע1 פ2 הם ברחו.\nעוד על הסדרה"
        assertTrue(ep("Default_Name.mp4", caption, title = "הבריחה", s = 1, e = 3) >= 55)
        // the show name appears only in the plot text: not a match
        val other = "שם אחר לגמרי ע1 פ3\nערוץ הסדרות\nתקציר: דמות מהסדרה הבריחה מופיעה כאן\nעוד"
        assertEquals(0, ep("Default_Name.mp4", other, title = "הבריחה", s = 1, e = 3))
    }

    @Test
    fun captionHeadingKeepsTitleAndEpisodeLines() {
        val h = TelegramSearchMatcher.captionHeading("🎬 סדרה חדשה\nהבריחה\nתקציר ארוך\nעונה 1 פרק 4\nעוד שורה")
        assertTrue(h, "הבריחה" in h && "פרק 4" in h && "עוד שורה" !in h)
    }

    @Test
    fun channelNamedForTheShow() {
        assertEquals(0, TelegramSearchMatcher.seriesChannelSeason("הבריחה 🔥", listOf("הבריחה")))
        assertEquals(0, TelegramSearchMatcher.seriesChannelSeason("הבריחה - כל הפרקים מתורגם HD", listOf("Escape", "הבריחה")))
        assertEquals(2, TelegramSearchMatcher.seriesChannelSeason("הבריחה עונה 2", listOf("הבריחה")))
        assertNull(TelegramSearchMatcher.seriesChannelSeason("הבריחה מדנמורה", listOf("הבריחה")))
        assertNull(TelegramSearchMatcher.seriesChannelSeason("סרטים וסדרות ישראליות", listOf("הבריחה")))
    }

    @Test
    fun channelPostsWithEpisodeOnly() {
        assertEquals(65, TelegramSearchMatcher.channelEpisodeScore("פרק 5.mp4", "", 1, 5, 0))
        assertEquals(75, TelegramSearchMatcher.channelEpisodeScore("x.mp4", "עונה 2 פרק 5", 2, 5, 0))
        assertEquals(0, TelegramSearchMatcher.channelEpisodeScore("פרק 5.mp4", "", 2, 5, 0)) // season unknown
        assertEquals(65, TelegramSearchMatcher.channelEpisodeScore("פרק 5.mp4", "", 2, 5, 2)) // channel says season 2
        assertEquals(0, TelegramSearchMatcher.channelEpisodeScore("פרק 15.mp4", "", 1, 5, 0))
        assertEquals(0, TelegramSearchMatcher.channelEpisodeScore("S02E05.mkv", "", 1, 5, 0))
        assertEquals(0, TelegramSearchMatcher.channelEpisodeScore("פרק 5.mp4", "", 1, 5, 2))
        assertEquals(65, TelegramSearchMatcher.channelEpisodeScore("Show - 05 1080p.mkv", "", 1, 5, 0))
        assertEquals(75, TelegramSearchMatcher.channelEpisodeScore("Show 1x05.mkv", "", 1, 5, 0))
        assertEquals(65, TelegramSearchMatcher.channelEpisodeScore("Default_Name.mp4", "הבריחה\nפרק 5 - הסוף\nתקציר: בפרק 7 בעונה הבאה", 1, 5, 0))
        assertEquals(0, TelegramSearchMatcher.channelEpisodeScore("Show 2023 1080p.mkv", "", 1, 5, 0))
    }
}
