package com.nuvio.app.shonti

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShontiMaxQualityTest {
    private fun better(a: String, b: String) =
        assertTrue(ShontiMaxQuality.ORDER.compare(ShontiMaxQuality.rankText(a), ShontiMaxQuality.rankText(b)) < 0, "$a should beat $b")

    @Test
    fun imaxRemuxBeatsSmallerEncode() {
        better(
            "Movie IMAX 2160p UHD BluRay REMUX HDR DTS-HD MA 5.1 📦 90 GB",
            "Movie 2160p WEB-DL DV HDR DDP5.1 Atmos 📦 30 GB",
        )
    }

    @Test
    fun orderSteps() {
        better("2160p WEB-DL", "1080p BluRay REMUX")
        better("2160p REMUX DV TrueHD Atmos", "2160p REMUX HDR10 TrueHD Atmos")
        better("2160p REMUX HDR TrueHD 7.1 Atmos", "2160p REMUX HDR DTS-HD MA 5.1")
        better("1080p WEB-DL IMAX", "1080p WEB-DL")
        better("1080p WEB-DL 12.4 GB", "1080p WEB-DL 3 GB")
        better("1080p WEB-DL", "1080p WEBRip")
    }

    @Test
    fun camIsLastAndPictureNeedsScreen() {
        assertEquals(-1, ShontiMaxQuality.rankText("2160p HDCAM").source)
        assertEquals(0, ShontiMaxQuality.rankText("2160p DV", showsPicture = { false }).picture)
    }

    @Test
    fun a1080pFileFromA4kDiscIs1080p() {
        assertEquals(3, ShontiMaxQuality.rankText("Dune.Part.Two.2024.1080p.UHD.BluRay.DV.HDR.x265").resolution)
        assertEquals(4, ShontiMaxQuality.rankText("Dune Part Two UHD BluRay").resolution)
    }
}
