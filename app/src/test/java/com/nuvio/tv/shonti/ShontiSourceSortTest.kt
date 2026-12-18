package com.nuvio.tv.shonti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiSourceSortTest {
    private fun facts(
        height: Int = 1080,
        hdr: ShontiHdrBucket = ShontiHdrBucket.SDR,
        fallback: Boolean = false,
        source: Int = 3,
        hevc: Boolean = true,
        av1: Boolean = false,
        size: Long? = 4L * ShontiSourceRules.GB,
    ) = ShontiSourceFacts(height, hdr, fallback, source, av1, hevc, avc = false, audio = 1, sizeBytes = size)

    private val tv4kDv = ShontiScreen(maxHeight = 2160, dolbyVision = true, hdr = true, av1Hardware = false)
    private val tv1080 = ShontiScreen(maxHeight = 1080, dolbyVision = false, hdr = false, av1Hardware = false)

    @Test
    fun `filters by resolution, picture, size and cinema copies`() {
        val f = ShontiSourceFilters(resolutions = setOf(ShontiResBucket.UHD))
        assertTrue(ShontiSourceRules.passes(f, facts(height = 2160)))
        assertFalse(ShontiSourceRules.passes(f, facts(height = 1080)))
        assertFalse(ShontiSourceRules.passes(f, facts(height = 0)))
        val dv = ShontiSourceFilters(hdr = setOf(ShontiHdrBucket.DV))
        assertTrue(ShontiSourceRules.passes(dv, facts(hdr = ShontiHdrBucket.DV)))
        assertFalse(ShontiSourceRules.passes(dv, facts(hdr = ShontiHdrBucket.HDR)))
        val small = ShontiSourceFilters(maxSizeGb = 5)
        assertTrue(ShontiSourceRules.passes(small, facts(size = 4L * ShontiSourceRules.GB)))
        assertFalse(ShontiSourceRules.passes(small, facts(size = 6L * ShontiSourceRules.GB)))
        assertFalse(ShontiSourceRules.passes(small, facts(size = null)))
        assertFalse(ShontiSourceRules.passes(ShontiSourceFilters(hideCam = true), facts(source = -1)))
        assertTrue(ShontiSourceRules.passes(ShontiSourceFilters(), facts(source = -1)))
    }

    @Test
    fun `size orders are stable and put unknown sizes last`() {
        val items = listOf("a" to 2L, "b" to 0L, "c" to 5L, "d" to 2L)
        assertEquals(listOf("c", "a", "d", "b"), ShontiSourceRules.bySize(items, true) { it.second }.map { it.first })
        assertEquals(listOf("a", "d", "c", "b"), ShontiSourceRules.bySize(items, false) { it.second }.map { it.first })
    }

    @Test
    fun `best match prefers what starts at once and fits the screen`() {
        fun score(screen: ShontiScreen, f: ShontiSourceFacts, cached: Boolean = true, plays: Boolean = true) =
            ShontiSourceRules.matchScore(screen, cached, plays, f, 7200)
        // A cached 1080p beats an uncached 4K.
        assertTrue(score(tv4kDv, facts()) > score(tv4kDv, facts(height = 2160, hdr = ShontiHdrBucket.DV), cached = false))
        // On a DV 4K TV, 4K DV beats 1080p SDR.
        assertTrue(score(tv4kDv, facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 20L * ShontiSourceRules.GB)) > score(tv4kDv, facts()))
        // On a 1080p SDR TV, 4K DV-only sinks below 1080p.
        assertTrue(score(tv1080, facts()) > score(tv1080, facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 20L * ShontiSourceRules.GB)))
        // AV1 without a hardware decoder sinks.
        assertTrue(score(tv4kDv, facts()) > score(tv4kDv, facts(av1 = true, hevc = false)))
        // A file this device can't play well sinks.
        assertTrue(score(tv4kDv, facts()) > score(tv4kDv, facts(height = 2160), plays = false))
        // A cinema copy is always last.
        assertTrue(score(tv4kDv, facts(source = -1)) < score(tv4kDv, facts(height = 480), cached = false))
    }

    @Test
    fun `the file's own marked size wins over a pack size`() {
        val size = ShontiSourceRules.sizeOf(null, listOf("Pack 196 GB ... 💾 2.9 GB"), textSize = 196L * ShontiSourceRules.GB)
        assertTrue(size!! in (2_900_000_000L..3_200_000_000L))
        assertEquals(10L, ShontiSourceRules.sizeOf(10L, listOf("💾 2 GB"), 0L))
    }

    @Test
    fun `filters survive saving`() {
        val f = ShontiSourceFilters(setOf(ShontiResBucket.UHD, ShontiResBucket.FHD), setOf(ShontiHdrBucket.DV), 20, true)
        assertEquals(f, ShontiSourceView.decode(ShontiSourceView.encode(f)))
        assertEquals(ShontiSourceFilters(), ShontiSourceView.decode("garbage;;99;"))
    }
}
