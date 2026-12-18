package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.telegram.TelegramStreams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShontiDubbedFirstTest {
    private fun s(name: String, addon: String, addonId: String = addon, description: String? = null, file: String? = null) =
        StreamItem(name = name, description = description, addonName = addon, addonId = addonId, behaviorHints = StreamBehaviorHints(filename = file))

    @Test
    fun dubbedTelegramIsDetected() {
        assertTrue(ShontiSourceTiers.isDubbedTelegram(s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "צעצוע_של_סיפור_5_2026_מדובב_1080p.mp4")))
        assertTrue(ShontiSourceTiers.isDubbedTelegram(s("1080p", "Stremiogram", file = "Toy.Story.5.2026.HebDub.1080p.mkv")))
        assertFalse(ShontiSourceTiers.isDubbedTelegram(s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "x.mkv סרטים מדובבים בערוץ")))
        assertFalse(ShontiSourceTiers.isDubbedTelegram(s("1080p", "Shonti Free", description = "Toy Story 5 מדובב")))
    }

    @Test
    fun tiersStayTheSame() {
        // Only one dubbed file is lifted (by SmartStreamRanking); the rest of Telegram keeps its tier.
        assertEquals(2, ShontiSourceTiers.bestMatchTier(s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "x מדובב 1080p.mp4")))
        assertEquals(3, ShontiSourceTiers.bestMatchTier(s("1080p", "Stremiogram", file = "x.HebDub.1080p.mkv")))
    }
}
