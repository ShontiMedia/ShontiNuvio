package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.telegram.TelegramStreams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShontiDubbedFirstTest {
    private fun s(name: String, addon: String, addonId: String = addon, description: String? = null, file: String? = null) =
        StreamItem(name = name, description = description, addonName = addon, addonId = addonId, behaviorHints = StreamBehaviorHints(filename = file))

    @Test
    fun dubbedTelegramBeatsCachedDebrid() {
        val dub = s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "צעצוע_של_סיפור_5_2026_מדובב_1080p.mp4\n🗣️ מדובב · 1080p")
        val stremiogramDub = s("1080p", "Stremiogram", file = "Toy.Story.5.2026.HebDub.1080p.mkv")
        val debrid = s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid")
        assertEquals(-1, ShontiSourceTiers.bestMatchTier(dub))
        assertEquals(-1, ShontiSourceTiers.bestMatchTier(stremiogramDub))
        assertTrue(ShontiSourceTiers.bestMatchTier(dub) < ShontiSourceTiers.bestMatchTier(debrid))
    }

    @Test
    fun notDubbedOrNotTelegramKeepsItsTier() {
        assertEquals(2, ShontiSourceTiers.bestMatchTier(s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "Toy.Story.5.2026.1080p.WEB.mp4")))
        assertEquals(2, ShontiSourceTiers.bestMatchTier(s("Telegram", "Telegram", TelegramStreams.SOURCE_ID, "x.mkv סרטים מדובבים בערוץ")))
        assertEquals(1, ShontiSourceTiers.bestMatchTier(s("1080p", "Shonti Free", description = "Toy Story 5 מדובב")))
    }
}
