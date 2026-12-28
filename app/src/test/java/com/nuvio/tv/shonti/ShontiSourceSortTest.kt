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
        assertTrue(ShontiSourceRules.passes(small, facts(size = null)))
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
    fun `best match weighs the measured speed`() {
        val heavy = facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 40L * ShontiSourceRules.GB) // about 48 Mbps
        fun score(f: ShontiSourceFacts, c: ShontiConnection?) = ShontiSourceRules.matchScore(tv4kDv, true, true, f, 7200, c)
        val slow = ShontiConnection(mbps = 30.0, maxFileMbps = 20.0)
        val fast = ShontiConnection(mbps = 300.0, maxFileMbps = 200.0)
        assertTrue(score(facts(), slow) > score(heavy, slow))
        assertTrue(score(heavy, fast) > score(facts(), fast))
        // Speed not learned yet: as before.
        assertTrue(score(heavy, null) > score(facts(), null))
        assertEquals(false, ShontiSourceRules.fitsSpeed(slow, heavy, 7200))
        assertEquals(true, ShontiSourceRules.fitsSpeed(slow, facts(), 7200))
        assertEquals(null, ShontiSourceRules.fitsSpeed(slow, facts(size = null), 7200))
        // A season pack's size on one episode says nothing about the episode.
        assertEquals(null, ShontiSourceRules.fitsSpeed(slow, facts(size = 200L * ShontiSourceRules.GB), 2700))
    }

    @Test
    fun `a file that can't hold what its label says loses to a real one`() {
        val gb = ShontiSourceRules.GB
        fun score(f: ShontiSourceFacts, known: Boolean = true) =
            ShontiSourceRules.matchScore(tv4kDv, true, true, f, 7200, runtimeKnown = known)
        val real4k = facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 20L * gb)
        val tiny4k = facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 2L * gb) // about 2.4 Mbps
        assertTrue(score(facts()) > score(tiny4k))
        assertTrue(score(real4k) > score(facts()))
        assertTrue(score(facts()) > score(real4k.copy(upscaled = true)))
        // The length is a guess (a short episode counted as a long one): the size proves nothing.
        assertFalse(ShontiSourceRules.isDoubtful(tiny4k, 7200, runtimeKnown = false))
        assertFalse(ShontiSourceRules.isDoubtful(facts(height = 2160, size = null), 7200, runtimeKnown = true))
        // A 6 GB "4K REMUX" isn't one; a 1080p HEVC web file of 1 GB is only small.
        assertTrue(ShontiSourceRules.isDoubtful(facts(height = 2160, source = 5, size = 6L * gb), 7200, true))
        assertFalse(ShontiSourceRules.isDoubtful(facts(size = gb), 7200, true))
        // A squeezed 1080p loses to its equal, but still beats one that has to be fetched first.
        val plain = facts(size = 2L * gb)
        val squeezed = plain.copy(squeezed = true)
        assertTrue(score(plain) > score(squeezed))
        assertTrue(score(squeezed) > ShontiSourceRules.matchScore(tv4kDv, false, true, plain, 7200, runtimeKnown = true))
    }

    @Test
    fun `enlarged and squeezed releases are read from the name`() {
        assertTrue(ShontiSourceRules.isUpscaled("Film.1999.2160p.AI.Upscaled.x265"))
        assertTrue(ShontiSourceRules.isUpscaled("Film 2160p Upscale"))
        assertFalse(ShontiSourceRules.isUpscaled("Film.2024.2160p.WEB-DL"))
        assertTrue(ShontiSourceRules.isSqueezed("Film.2020.1080p.BluRay.x264-[YTS.MX]"))
        assertFalse(ShontiSourceRules.isSqueezed("Film.2020.1080p.BluRay.x264-SPARKS"))
    }

    @Test
    fun `a dub into a foreign language is read from the name`() {
        val dubs = listOf(
            "Film.2026.2160p.WEB-DL.Hindi.Dubbed.x265", "Film 2026 1080p Dublado", "Film.2026.TRUEFRENCH.1080p", "Film.2026.VFF.2160p",
            "Film 2026 iTA.DUB 1080p", "Film.2026.Dubbed.1080p.English.Subs", "Film 2026 LATINO 1080p", "\u0424\u0438\u043B\u044C\u043C 2026 \u0414\u0443\u0431\u043B\u044F\u0436 1080p",
        )
        dubs.forEach { assertTrue(it, ShontiSourceRules.isForeignDub(it)) }
        val fine = listOf(
            "Film.2026.2160p.WEB-DL.x265", "Film.2026.Hebrew.Dubbed.1080p", "Film.2026.HebDub.1080p", "\u05D4\u05E1\u05E8\u05D8 \u05DE\u05D3\u05D5\u05D1\u05D1 1080p",
            "Film.2026.MULTi.VFF.2160p", "Film 2026 Hindi Dubbed Dual Audio", "Film 2026 Dubbed Hindi + English", "Anime S01E01 English Dubbed",
            "The.Double.2013.1080p.BluRay", "Double.Indemnity.1944.1080p", "Film.2026.KOREAN.1080p.WEB-DL",
        )
        fine.forEach { assertFalse(it, ShontiSourceRules.isForeignDub(it)) }
    }

    @Test
    fun `a foreign dub loses to any plain file but beats a cinema copy`() {
        val dub = facts(height = 2160, hdr = ShontiHdrBucket.DV, size = 20L * ShontiSourceRules.GB).copy(foreignDub = true)
        val best = ShontiSourceRules.matchScore(tv4kDv, true, true, dub, 7200)
        assertTrue(ShontiSourceRules.matchScore(tv4kDv, false, true, facts(), 7200) > best)
        assertTrue(best > ShontiSourceRules.matchScore(tv4kDv, true, true, facts(source = -1), 7200))
    }

    @Test
    fun `full screen resolution is named only when the file has it`() {
        assertEquals(ShontiResBucket.UHD, ShontiSourceRules.fullScreenRes(tv4kDv, facts(height = 2160)))
        assertEquals(null, ShontiSourceRules.fullScreenRes(tv4kDv, facts(height = 1080)))
        assertEquals(ShontiResBucket.FHD, ShontiSourceRules.fullScreenRes(tv1080, facts(height = 1080)))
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
