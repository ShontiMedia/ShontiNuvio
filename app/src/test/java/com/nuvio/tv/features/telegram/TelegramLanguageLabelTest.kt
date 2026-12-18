package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramLanguageLabelTest {
    @Test fun fileNameWithoutSubsWinsOverPostText() {
        assertEquals(
            "🗣️ מדובב · ללא תרגום מובנה",
            TelegramSearchMatcher.languageLabel(
                "הקול_בראש_2_ללא_תרגום_מובנה_רק_דיבוב.mp4",
                "הקול בראש 2 [2024] / מדובב לעברית / תרגום מובנה",
            ),
        )
    }

    @Test fun builtInSubsStillShown() {
        assertEquals("תרגום מובנה", TelegramSearchMatcher.languageLabel("Movie.2024.1080p_תרגום_מובנה.mkv", ""))
    }
}
