package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Test

class ShontiSourceTiersTest {
    private fun s(name: String, addon: String, description: String = "") = Stream(
        name = name, title = "x", description = description, url = "https://x/$addon.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private fun group(addon: String, vararg streams: Stream) = AddonStreams(addon, null, streams.toList())

    @Test fun bestMatchOrderIsDebridFreeOurTelegramOtherTelegram() {
        val free = group("Shonti Free", s("Shonti Free 1080p", "Shonti Free", "🌐 P2P"))
        val stremiogram = group("Stremiogram", s("Stremiogram 1080p", "Stremiogram"))
        val ours = group("Telegram", s("Telegram", "Telegram"))
        val debrid = group("Shonti Debrid", s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid"))
        val out = ShontiSourceTiers.orderGroups(listOf(free, stremiogram, ours, debrid))
        assertEquals(listOf("Shonti Debrid", "Shonti Free", "Telegram", "Stremiogram"), out.map { it.addonName })
    }

    @Test fun stremiogramCountsAsTelegram() {
        assertEquals(3, ShontiSourceTiers.bestMatchTier(s("1080p", "Stremiogram")))
        assertEquals(2, ShontiSourceTiers.tier(s("1080p", "Stremiogram")))
        assertEquals(2, ShontiSourceTiers.bestMatchTier(s("Telegram", "Telegram")))
    }

    @Test fun uncachedDebridGoesWithFree() {
        assertEquals(1, ShontiSourceTiers.bestMatchTier(s("⏳ ממתין • 1080p • RD", "Shonti Debrid")))
    }

    @Test fun sameTierKeepsAddonOrder() {
        val a = group("A", s("RD ⚡", "A"))
        val b = group("B", s("RD ⚡", "B"))
        assertEquals(listOf("A", "B"), ShontiSourceTiers.orderGroups(listOf(a, b)).map { it.addonName })
    }
}
