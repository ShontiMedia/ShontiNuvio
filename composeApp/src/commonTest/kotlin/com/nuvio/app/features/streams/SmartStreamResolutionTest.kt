package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

/** The size written in a release name wins over "UHD" / "4K", which also name the disc a 1080p file was made from. */
class SmartStreamResolutionTest {
    private val gib = 1024L * 1024 * 1024

    private fun s(card: String, file: String, sizeGib: Double) = StreamItem(
        name = "$card • TB • 🏆 מאוחסן",
        description = "Dune Part Two (2024)",
        url = "https://x/$file",
        addonName = "Shonti Debrid",
        addonId = "shonti-debrid",
        behaviorHints = StreamBehaviorHints(filename = file, videoSize = (sizeGib * gib).toLong()),
    )

    private val from4kDisc = s("1080p", "Dune.Part.Two.2024.1080p.UHD.BluRay.DDPA.5.1.DV.HDR10.x265-GRP.mkv", 14.4)
    private val real4k = s("4K", "Dune.Part.Two.2024.2160p.WEB-DL.DDPA5.1.DV.HDR10.H.265-GRP.mkv", 14.4)

    private fun lines(name: String) = SmartStreamQuality.read(s("x", name, 1.0)).resolution?.lines

    @Test
    fun writtenSizeWins() {
        assertEquals(1080, SmartStreamQuality.read(from4kDisc).resolution?.lines)
        assertEquals(2160, SmartStreamQuality.read(real4k).resolution?.lines)
        assertEquals(1080, lines("Movie.4K.Remastered.1080p.BluRay.mkv"))
        assertEquals(2160, lines("Movie.UHD.BluRay.mkv"))
        assertEquals(1080, lines("Movie.FHD.mkv"))
        assertEquals(720, lines("Movie.720p.mkv"))
    }

    private fun device(shortSide: Int, longSide: Int) = SmartDeviceProfile(
        screen = SmartScreenInfo(longSide, shortSide, SmartHdr.entries.toSet(), true, false, true, false, false),
        onWifi = true,
        memoryMb = 7600,
    )

    @Test
    fun real4kComesFirstAndTheButtonPlaysTheFirstCard() {
        val state = StreamsUiState(
            groups = listOf(AddonStreamGroup(addonName = "Shonti Debrid", addonId = "shonti-debrid", streams = listOf(from4kDisc, real4k), isLoading = false)),
        )
        for (maxQuality in listOf(false, true)) {
            val out = SmartStreamRanking.compute(
                state, state, SmartStreamSettings(maxQualityFirst = maxQuality), device(1206, 2622), debridEnabled = false, isEpisode = false,
            )
            assertEquals(listOf(real4k, from4kDisc), out.sortedStreams)
            assertEquals(real4k, out.best?.stream)
        }
    }
}
