package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

/** "Play best" follows the viewer's filters (owner 2027-01-02). */
class SmartStreamBestFilterTest {
    private fun s(file: String) = StreamItem(
        name = file,
        url = "https://x/$file",
        addonName = "Shonti Debrid",
        addonId = "shonti-debrid",
        behaviorHints = StreamBehaviorHints(filename = file, videoSize = 8L * 1024 * 1024 * 1024),
    )

    private val hdr = s("Movie.2024.2160p.WEB-DL.DV.HDR10.H.265.mkv")
    private val sdr = s("Movie.2024.1080p.WEB-DL.H.264.mkv")
    private val cam = s("Movie.2024.1080p.HDCAM.x264.mkv")
    private val device = SmartDeviceProfile(
        screen = SmartScreenInfo(3200, 1440, SmartHdr.entries.toSet(), true, false, true, false, false),
        onWifi = true,
        memoryMb = 7600,
    )

    private fun best(streams: List<StreamItem>, filters: SmartStreamFilters): StreamItem? {
        val state = StreamsUiState(groups = listOf(AddonStreamGroup("Shonti Debrid", "shonti-debrid", streams)))
        return SmartStreamRanking.compute(
            state, state, SmartStreamSettings(filters = filters), device, debridEnabled = false, isEpisode = false,
        ).best?.stream
    }

    @Test
    fun bestComesFromTheFilteredList() {
        val all = listOf(hdr, sdr)
        assertEquals(hdr, best(all, SmartStreamFilters()))
        assertEquals(sdr, best(all, SmartStreamFilters(hdr = setOf(SmartHdrFilter.SDR))))
        assertEquals(null, best(listOf(hdr), SmartStreamFilters(hdr = setOf(SmartHdrFilter.SDR))))
    }

    @Test
    fun camOnlyWhenThereIsNothingElse() {
        assertEquals(sdr, best(listOf(cam, sdr), SmartStreamFilters()))
        assertEquals(cam, best(listOf(cam), SmartStreamFilters()))
    }
}
