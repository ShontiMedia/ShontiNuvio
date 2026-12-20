package com.nuvio.tv.ui.screens.player.seekpreview.engine

import com.nuvio.tv.ui.screens.player.seekpreview.isHlsPreviewSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPreviewProviderTest {
    @Test fun `cheapest variant with a usable picture is chosen`() {
        val variants = listOf(
            HlsVariantInfo(1080, 5_500_000, "avc1.640028,mp4a.40.2"),
            HlsVariantInfo(360, 500_000, "avc1.64001e,mp4a.40.2"),
            HlsVariantInfo(90, 80_000, "avc1.64000a"),
            HlsVariantInfo(-1, 64_000, "mp4a.40.2"),
        )
        assertEquals(1, hlsPreviewVariant(variants))
    }

    @Test fun `variants without sizes still give one, audio only gives none`() {
        assertEquals(1, hlsPreviewVariant(listOf(HlsVariantInfo(-1, 900, null), HlsVariantInfo(-1, 500, null))))
        assertEquals(-1, hlsPreviewVariant(listOf(HlsVariantInfo(-1, 64_000, "mp4a.40.2"))))
    }

    @Test fun `segment under a position`() {
        val starts = longArrayOf(0, 10_000_000, 20_000_000)
        assertEquals(0, hlsSegmentIndex(starts, 0))
        assertEquals(0, hlsSegmentIndex(starts, 9_999_999))
        assertEquals(1, hlsSegmentIndex(starts, 10_000_000))
        assertEquals(2, hlsSegmentIndex(starts, 99_000_000))
        assertEquals(-1, hlsSegmentIndex(longArrayOf(), 5))
    }

    @Test fun `iv is padded and trimmed to 16 bytes`() {
        assertArrayEquals(ByteArray(15) + 0x1f, hlsIv("1f"))
        assertArrayEquals(ByteArray(16) { 0xff.toByte() }, hlsIv("0x" + "ff".repeat(16)))
    }

    @Test fun `hls is known by address or type`() {
        assertTrue(isHlsPreviewSource("https://host/play/kan/abc.m3u8?x=1", null))
        assertTrue(isHlsPreviewSource("https://host/play/abc", "application/x-mpegURL"))
        assertFalse(isHlsPreviewSource("https://host/film.mkv", "video/x-matroska"))
    }
}
