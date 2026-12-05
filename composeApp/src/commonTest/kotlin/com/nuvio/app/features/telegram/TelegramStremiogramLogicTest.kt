package com.nuvio.app.features.telegram

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class TelegramStremiogramLogicTest {
    @Test
    fun hebrewOnlyShowGetsHebrewEpisodeQueries() {
        val q = TelegramSearchMatcher.buildSeriesQueries("הבריחה", 1, 5)
        assertTrue("הבריחה ע1 פ5" in q, q.toString())
        assertTrue("הבריחה עונה 1 פרק 5" in q, q.toString())
        assertTrue("הבריחה פרק 5" in q, q.toString())
    }

    @Test
    fun showWithHebrewNameUsesItForHebrewNotation() {
        val q = TelegramSearchMatcher.buildSeriesQueries("Shōgun", 2, 3, localizedTitle = "שוגון")
        assertTrue("שוגון ע2 פ3" in q, q.toString())
        assertTrue("shogun s02e03" in q, q.toString())
        assertFalse(q.any { "פרק 3" in it && "עונה" !in it }, q.toString())
    }

    @Test
    fun noSubtitlesIsNotHebrew() {
        assertFalse(TelegramSearchMatcher.hasHebrewTag("Movie.2020.1080p.mkv", "ללא תרגום"))
        assertEquals("ללא תרגום מובנה", TelegramSearchMatcher.languageLabel("Movie.2020.1080p.mkv", "ללא תרגום"))
    }

    @Test
    fun subtitleKinds() {
        assertEquals("🤖 תרגום מכונה", TelegramSearchMatcher.languageLabel("סרט ת.מכונה.mkv", ""))
        assertEquals("תרגום מובנה", TelegramSearchMatcher.languageLabel("Movie.2020.HebSub.mkv", ""))
        assertEquals("תרגום מובנה", TelegramSearchMatcher.languageLabel("Default_Name.mkv", "תרגום מובנה"))
        assertEquals("עברית", TelegramSearchMatcher.languageLabel("Movie.2020.mkv", "כתוביות בעברית"))
        assertEquals("🗣️ מדובב · תרגום מובנה", TelegramSearchMatcher.languageLabel("סרט מדובב ת.מובנה.mkv", ""))
        assertEquals("", TelegramSearchMatcher.languageLabel("Movie.2020.1080p.mkv", ""))
        assertEquals("", TelegramSearchMatcher.languageLabel("את מכונת הזמן.mkv", "")) // not "ת מכונה"
    }

    @Test
    fun otherLanguageDubsAreNotHebrewDubs() {
        assertFalse(TelegramSearchMatcher.isDubbed("וואן פיס דיבוב יפני.mkv", ""))
        assertFalse(TelegramSearchMatcher.isDubbed("Default_Name.mkv", "סרטים מדובבים בערוץ"))
        assertFalse(TelegramSearchMatcher.isDubbed("x.mkv", "מדובב לאנגלית"))
        assertTrue(TelegramSearchMatcher.isDubbed("x.mkv", "מדובב לעברית"))
    }

    @Test
    fun qualityFileNameFirstThenCaption() {
        assertEquals("1080p", TelegramSearchMatcher.quality("Movie.2020.1080p.mkv", "480p 720p 1080p"))
        assertEquals("720p", TelegramSearchMatcher.quality("Default_Name.mp4", "איכות 720p"))
        assertEquals("CAM", TelegramSearchMatcher.quality("Movie.2024.HDTS.mkv", ""))
        assertEquals("CAM", TelegramSearchMatcher.quality("Movie 2024 TS.mkv", ""))
        assertEquals("HD", TelegramSearchMatcher.quality("Movie.2024.WEB-DL.ts", ""))
        assertEquals("4K", TelegramSearchMatcher.quality("Movie.2024.2160p.mkv", ""))
        // An episode number or a size is not a resolution.
        assertEquals("1080p", TelegramSearchMatcher.quality("One.Piece.360.1080p.mkv", ""))
        assertEquals("HD", TelegramSearchMatcher.quality("Naruto 480.mkv", ""))
        assertEquals("HD", TelegramSearchMatcher.quality("Movie.2020.720MB.mkv", ""))
        assertEquals("1080p", TelegramSearchMatcher.quality("Show.S01E05.1920x1080.mkv", ""))
        assertEquals("720p", TelegramSearchMatcher.quality("Movie.72op.mkv", ""))
        assertTrue(TelegramSearchMatcher.qualityRank("1080p") < TelegramSearchMatcher.qualityRank("480p"))
        assertTrue(TelegramSearchMatcher.qualityRank("HD") < TelegramSearchMatcher.qualityRank("CAM"))
    }

    @Test
    fun accentsAreFolded() {
        assertEquals("Shogun", TelegramSearchMatcher.foldAccents("Shōgun"))
        assertTrue(TelegramSearchMatcher.score("Shogun.S01E01.1080p.mkv", "", "Shōgun", year = null, season = 1, episode = 1) >= 55)
    }

    @Test
    fun hebrewReleaseByLetters() {
        assertTrue(TelegramSearchMatcher.isHebrewRelease("הבריחה ע1פ5.mkv", ""))
        assertFalse(TelegramSearchMatcher.isHebrewRelease("Escape.S01E05.mkv", ""))
        assertFalse(TelegramSearchMatcher.isHebrewRelease("Escape.S01E05.mkv", "ללא תרגום"))
    }
}
