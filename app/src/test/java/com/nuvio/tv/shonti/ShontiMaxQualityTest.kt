package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiMaxQualityTest {
    private fun s(name: String, description: String = "", addon: String = "Shonti Debrid") = Stream(
        name = name, title = "x", description = description, url = "https://x/${name.hashCode()}.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private val all: (Stream) -> Boolean = { true }

    @Test fun imaxRemuxBeatsSmallerEncode() {
        // The user's case: 30 GB 4K encode listed before a 90 GB 4K IMAX remux with DTS-HD MA.
        val encode = s("🏆 מאוחסן • 2160p • TB", "Movie 2160p WEB-DL DV HDR DDP5.1 Atmos 📦 30 GB")
        val remux = s("🏆 מאוחסן • 2160p • TB", "Movie IMAX 2160p UHD BluRay REMUX HDR DTS-HD MA 5.1 📦 90 GB")
        assertEquals(listOf(remux, encode), ShontiMaxQuality.sort(listOf(encode, remux), all))
    }

    @Test fun resolutionFirstThenSourceThenPictureThenAudioThenSize() {
        val k4web = ShontiMaxQuality.rankText("2160p WEB-DL")
        val fhdRemux = ShontiMaxQuality.rankText("1080p BluRay REMUX")
        assertTrue(ShontiMaxQuality.ORDER.compare(k4web, fhdRemux) < 0)
        val dv = ShontiMaxQuality.rankText("2160p BluRay REMUX DV TrueHD Atmos")
        val hdr = ShontiMaxQuality.rankText("2160p BluRay REMUX HDR10 TrueHD Atmos")
        assertTrue(ShontiMaxQuality.ORDER.compare(dv, hdr) < 0)
        val atmos = ShontiMaxQuality.rankText("2160p REMUX HDR TrueHD 7.1 Atmos")
        val ma = ShontiMaxQuality.rankText("2160p REMUX HDR DTS-HD MA 5.1")
        assertTrue(ShontiMaxQuality.ORDER.compare(atmos, ma) < 0)
        val big = ShontiMaxQuality.rankText("1080p WEB-DL 12.4 GB")
        val small = ShontiMaxQuality.rankText("1080p WEB-DL 3 GB")
        assertTrue(ShontiMaxQuality.ORDER.compare(big, small) < 0)
    }

    @Test fun camLastAndWebripBelowWebdl() {
        assertEquals(-1, ShontiMaxQuality.rankText("2160p HDCAM").source)
        assertEquals(2, ShontiMaxQuality.rankText("1080p WEBRip").source)
        assertEquals(3, ShontiMaxQuality.rankText("1080p WEB-DL").source)
    }

    @Test fun onlyCachedDebridMovesUpAndCardStaysFirst() {
        val card = Stream(
            name = "מתי יגיע לרשת?", title = "x", description = null, url = null, ytId = null, infoHash = null,
            fileIdx = null, externalUrl = "https://t.me/MoviesOnlineDates", behaviorHints = null, addonName = "Shonti Debrid", addonLogo = null,
        )
        val free = s("Shonti Free 2160p REMUX", "🌐 P2P", addon = "Shonti Free")
        val cached = s("🏆 מאוחסן • 1080p • TB", "WEB-DL")
        assertEquals(listOf(card, cached, free), ShontiMaxQuality.sort(listOf(card, free, cached), all))
    }

    @Test fun pinBestFirstKeepsCardOnTop() {
        val card = Stream(
            name = "מתי יגיע לרשת?", title = "x", description = null, url = null, ytId = null, infoHash = null,
            fileIdx = null, externalUrl = "https://t.me/MoviesOnlineDates", behaviorHints = null, addonName = "A", addonLogo = null,
        )
        val a = s("🏆 מאוחסן • 1080p • RD", "WEB-DL")
        val b = s("🏆 מאוחסן • 2160p • TB", "BluRay REMUX")
        assertEquals(listOf(card, b, a), ShontiMaxQuality.pinBestFirst(listOf(card, a, b), all))
    }

    @Test fun deviceMisfitsStayOut() {
        val heavy = s("🏆 מאוחסן • 2160p • TB", "REMUX DV")
        val ok = s("🏆 מאוחסן • 1080p • TB", "WEB-DL")
        assertEquals(listOf(ok, heavy), ShontiMaxQuality.sort(listOf(heavy, ok)) { it === ok })
    }

    @Test fun a1080pFileFromA4kDiscIs1080p() {
        assertEquals(3, ShontiMaxQuality.rankText("Dune.Part.Two.2024.1080p.UHD.BluRay.DV.HDR.x265").resolution)
        assertEquals(4, ShontiMaxQuality.rankText("Dune.Part.Two.2024.2160p.UHD.BluRay.x265").resolution)
        assertEquals(4, ShontiMaxQuality.rankText("Dune Part Two UHD BluRay").resolution)
    }
}
