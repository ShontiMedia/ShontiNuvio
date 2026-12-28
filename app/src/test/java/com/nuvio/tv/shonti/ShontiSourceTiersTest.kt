package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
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

    @Test fun israeliChannelsComeFirst() {
        val il = group("ערוצי ישראל", s("ערוצי ישראל\nכאן 11", "ערוצי ישראל"))
        val ours = group("Telegram", s("Telegram", "Telegram"))
        val debrid = group("Shonti Debrid", s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid"))
        val out = ShontiSourceTiers.orderGroups(listOf(ours, debrid, il))
        assertEquals(listOf("ערוצי ישראל", "Shonti Debrid", "Telegram"), out.map { it.addonName })
        val yt = s("ערוצי ישראל\nכאן 11", "ערוצי ישראל").copy(url = null, ytId = "abc")
        assertEquals(false, ShontiSourceTiers.isIlVod(yt))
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

    @Test fun oneDubbedTelegramFileFitForTheDeviceGoesFirst() {
        val card = Stream(
            name = "מתי יגיע לרשת?", title = "x", description = null, url = null, ytId = null, infoHash = null, fileIdx = null,
            externalUrl = "https://t.me/MoviesOnlineDates", behaviorHints = null, addonName = "TWILIGHT", addonLogo = null,
        )
        val debrid = s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid")
        val tgPlain = s("Telegram", "Telegram", "Toy.Story.5.2026.1080p.WEB.mp4")
        val dub4k = s("Telegram", "Telegram", "צעצוע_של_סיפור_5_מדובב_2160p.mkv")
        val dub1080 = s("Telegram", "Telegram", "צעצוע_של_סיפור_5_מדובב_1080p.mp4")
        val dub720 = s("1080p", "Stremiogram", "Toy.Story.5.HebDub.720p.mkv")
        val list = listOf(card, debrid, tgPlain, dub4k, dub1080, dub720)
        val out = ShontiDubbedPick.pinFirst(list, maxLines = 1080) { true }
        assertEquals(listOf(card, dub1080, debrid, tgPlain, dub4k, dub720), out)
        // a 4K screen takes the 4K dub; a file the device can't play is skipped
        assertEquals(dub4k, ShontiDubbedPick.best(list, 2160) { true })
        assertEquals(dub720, ShontiDubbedPick.best(list, 1080) { it === dub720 })
        // only the dub moves; the release-dates card stays first, Telegram tiers unchanged
        assertEquals(2, ShontiSourceTiers.bestMatchTier(dub1080))
        val noDub = listOf(card, debrid, tgPlain)
        assertEquals(noDub, ShontiDubbedPick.pinFirst(noDub, 1080) { true })
    }

    private fun inAppTb(addon: String) = s("FHD TB Instant", addon).copy(
        debridCacheStatus = StreamDebridCacheStatus("torbox", "TorBox", StreamDebridCacheState.CACHED),
    )

    @Test fun flatListPutsDebridAboveFreeFilesOfAMixedAddon() {
        val animeFree = s("Shonti Data 1080p", "Shonti-Heb-Anime-Data", "🌐 P2P")
        val animeTb = inAppTb("Shonti-Heb-Anime-Data")
        val debrid = s("🏆 מאוחסן • 1080p • RD", "Shonti Debrid")
        val tg = s("Telegram", "Telegram")
        val out = ShontiSourceTiers.orderFlat(listOf(animeFree, animeTb, tg, debrid))
        // Owner 2026-12-19: our debrid add-on first, then the app's own debrid ("TB Instant") on Data files.
        assertEquals(listOf(debrid, animeTb, animeFree, tg), out)
    }

    @Test fun inAppDebridGroupGoesBelowShontiDebrid() {
        val data = group("Shonti-Heb-Anime-Data", inAppTb("Shonti-Heb-Anime-Data"), s("Data 1080p", "Shonti-Heb-Anime-Data", "🌐 P2P"))
        val debrid = group("Shonti Debrid", s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid"))
        val free = group("Shonti Free", s("Shonti Free 1080p", "Shonti Free", "🌐 P2P"))
        val tg = group("Telegram", s("Telegram", "Telegram"))
        assertEquals(
            listOf("Shonti Debrid", "Shonti-Heb-Anime-Data", "Shonti Free", "Telegram"),
            ShontiSourceTiers.orderGroups(listOf(tg, data, free, debrid)).map { it.addonName },
        )
        assertEquals(0, ShontiSourceTiers.bestMatchTier(inAppTb("x")))
    }

    @Test fun hebrewAudioDebridFirstInsideDebrid() {
        val foreign = s("TB Instant 1080p", "Shonti-Heb-Anime-Data", "Divertida.Mente.2.1080p")
        val hebrew = s("🏆 מאוחסן • 1080p • RD", "Shonti Debrid", "Inside.Out.2.FuryX\n🗣️ 🇬🇧,🇮🇱")
        val free = s("Shonti Data 1080p", "Shonti-Heb-Anime-Data", "🌐 P2P")
        assertEquals(listOf(hebrew, foreign, free), ShontiSourceTiers.orderFlat(listOf(foreign, free, hebrew)))
        assertEquals(listOf(foreign, hebrew, free), ShontiSourceTiers.orderFlat(listOf(foreign, free, hebrew), hebrewDubFirst = false))
    }

    @Test fun flatListKeepsTheIncomingOrderInsideEachTier() {
        val mixed = (0 until 300).map { i ->
            when (i % 5) {
                0 -> s("Telegram", "Stremiogram", "$i")
                1 -> s("Shonti Data 1080p", "Shonti Data", "🌐 P2P $i")
                2 -> s("🏆 מאוחסן • 1080p • RD", "Shonti Debrid", "$i")
                3 -> inAppTb("Shonti Data").copy(description = "$i")
                else -> s("🏆 מאוחסן • 1080p • RD", "Shonti Debrid", "$i\n🗣️ 🇬🇧,🇮🇱")
            }
        }
        val out = ShontiSourceTiers.orderFlat(mixed)
        val expected = listOf(4, 2, 3, 1, 0).flatMap { kind -> mixed.filterIndexed { i, _ -> i % 5 == kind } }
        assertEquals(expected, out)
    }

    @Test fun shontiDebridComesBeforeShontiMobile() {
        assertEquals(
            listOf("A", "Shonti Debrid", "Shonti Debrid (2)", "Shonti Mobile", "B"),
            ShontiSourceTiers.mobileAfterDebrid(listOf("Shonti Mobile", "A", "Shonti Debrid", "Shonti Debrid (2)", "B")),
        )
        // The 1080p instance's own name, and lists where nothing has to move.
        assertEquals(
            listOf("Shonti Debrid", "Shonti Debrid (1080p Max)"),
            ShontiSourceTiers.mobileAfterDebrid(listOf("Shonti Debrid (1080p Max)", "Shonti Debrid")),
        )
        for (same in listOf(listOf("Shonti Mobile", "A"), listOf("Shonti Debrid", "A", "Shonti Mobile"), emptyList())) {
            assertEquals(same, ShontiSourceTiers.mobileAfterDebrid(same))
        }

        val mobile = group("Shonti Mobile", s("🏆 מאוחסן • 1080p • TB", "Shonti Mobile"))
        val debrid = group("Shonti Debrid", s("🏆 מאוחסן • 4K • TB", "Shonti Debrid"))
        val ordered = ShontiSourceTiers.orderGroups(
            com.nuvio.tv.core.player.StreamAutoPlaySelector.orderAddonStreams(
                listOf(mobile, debrid), listOf("Shonti Mobile", "Shonti Debrid"),
            ),
        )
        assertEquals(listOf("Shonti Debrid", "Shonti Mobile"), ordered.map { it.addonName })
        assertEquals(
            listOf("Shonti Debrid", "Shonti Mobile"),
            ShontiSourceTiers.orderFlat(ordered.flatMap { it.streams }).map { it.addonName },
        )
    }
}
