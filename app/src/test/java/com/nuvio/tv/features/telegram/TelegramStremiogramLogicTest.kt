package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramStremiogramLogicTest {
    @Test
    fun hebrewOnlyShowGetsHebrewEpisodeQueries() {
        val q = TelegramSearchMatcher.buildSeriesQueries("הבריחה", 1, 5)
        assertTrue(q.toString(), "הבריחה ע1 פ5" in q)
        assertTrue(q.toString(), "הבריחה עונה 1 פרק 5" in q)
        assertTrue(q.toString(), "הבריחה פרק 5" in q)
    }

    @Test
    fun showWithHebrewNameUsesItForHebrewNotation() {
        val q = TelegramSearchMatcher.buildSeriesQueries("Shōgun", 2, 3, localizedTitle = "שוגון")
        assertTrue(q.toString(), "שוגון ע2 פ3" in q)
        assertTrue(q.toString(), "shogun s02e03" in q)
        assertFalse(q.toString(), q.any { "פרק 3" in it && "עונה" !in it })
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
