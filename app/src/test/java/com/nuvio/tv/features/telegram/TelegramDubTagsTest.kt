package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramDubTagsTest {
    @Test
    fun hebrewDubsAreRecognised() {
        listOf(
            "Frozen.2013.1080p.HebDub.mkv",
            "Frozen.2013.Heb.Dub.mp4",
            "Frozen 2013 Hebrew Dub.mkv",
            "לשבור את הקרח מדובב.mp4",
            "לשבור את הקרח (2013) דיבוב לעברית.mkv",
        ).forEach { assertTrue(it, TelegramSearchMatcher.isDubbed(it, "")) }
        assertTrue(TelegramSearchMatcher.isDubbed("Default_Name.mkv", "לשבור את הקרח - מדובב לעברית"))
    }

    @Test
    fun subsAndOtherLanguagesAreNotDubs() {
        listOf(
            "Frozen.2013.1080p.HebSub.mkv",
            "לשבור את הקרח מתורגם.mkv",
            "Frozen.2013.Hindi.Dubbed.mkv",
            "Frozen.2013.1080p.WEB-DL.mkv",
        ).forEach { assertFalse(it, TelegramSearchMatcher.isDubbed(it, "")) }
    }

    @Test
    fun hebDubCountsAsHebrew() {
        assertTrue(TelegramSearchMatcher.HEBREW_TAGS.containsMatchIn("Frozen.2013.HebDub.mkv"))
    }

    @Test
    fun noBuiltInSubtitlesIsNotLabelledAsBuiltIn() {
        val file = "הקול_בראש_2_ללא_תרגום_מובנה_רק_דיבוב_VFK_FKUK_הכול_כללו.mp4"
        assertEquals("🗣️ מדובב · ללא תרגום מובנה", TelegramSearchMatcher.languageLabel(file, "הקול בראש 2 - 2024"))
        // the file name wins over the caption
        assertEquals("🗣️ מדובב · ללא תרגום מובנה", TelegramSearchMatcher.languageLabel(file, "תרגום מובנה"))
        assertEquals("ללא תרגום מובנה", TelegramSearchMatcher.languageLabel("Movie.2024.mkv", "ללא תרגום מובנה"))
        assertEquals("🗣️ מדובב · תרגום מובנה", TelegramSearchMatcher.languageLabel("סרט_מדובב_תרגום_מובנה.mp4", ""))
    }
}
