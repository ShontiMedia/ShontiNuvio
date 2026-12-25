package com.nuvio.tv.shonti.device

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Audio
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Level
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.VideoCodec
import com.nuvio.tv.shonti.device.ShontiDeviceFilter.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class ShontiDeviceFilterTest {

    private fun stream(name: String) = Stream(
        name = "Torrentio", title = name, description = null, url = "https://x/y.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "A", addonLogo = null,
    )

    private val hw4k = VideoCodec(Level.HARDWARE, 3840, 2160, 60, uhd = true)
    private val hw1080 = VideoCodec(Level.HARDWARE, 1920, 1080, 60, uhd = false)

    private fun caps(
        dvP5: Boolean = false,
        hevc10: VideoCodec = hw4k,
        av1: VideoCodec = VideoCodec(Level.NONE),
        hdr: Boolean = true,
        truehd: Audio = Audio.DECODED,
        screenHeight: Int = 2160,
    ) = ShontiDeviceCaps.Caps(
        hdrKnown = true, displayDv = false, displayHdr10 = hdr, displayHdr10Plus = false, displayHlg = false,
        dvP5 = dvP5, dvP7 = false, dvP8 = false,
        avc = hw4k, hevc = hw4k, hevc10 = hevc10, av1 = av1,
        aac = Audio.DECODED, ac3 = Audio.DECODED, eac3 = Audio.DECODED, atmos = Audio.NONE, dts = Audio.DECODED, truehd = truehd,
        displayMaxHeight = screenHeight,
    )

    private fun v(c: ShontiDeviceCaps.Caps, name: String) = ShontiDeviceFilter.verdict(c, ShontiDeviceFilter.parse(stream(name)))

    @Test fun uhdOnFullHdScreenLowered() =
        assertEquals(Verdict.LOWER, v(caps(screenHeight = 1080), "Movie.2160p.UHD.BluRay.REMUX.HDR10.HEVC.TrueHD"))

    @Test fun uhdOnUnknownScreenOk() = assertEquals(Verdict.OK, v(caps(screenHeight = 0), "Movie.2160p.WEB-DL.HDR10.HEVC"))

    @Test fun plain1080pAlwaysOk() = assertEquals(Verdict.OK, v(caps(), "Movie 2023 1080p WEB-DL x264 AAC"))

    @Test fun dvProfile5HiddenWithoutDecoder() =
        assertEquals(Verdict.HIDE, v(caps(), "Show.S01E01.2160p.NF.WEB-DL.DDP5.1.Atmos.DV.H.265-FLUX"))

    @Test fun dvProfile5OkWithDecoder() =
        assertEquals(Verdict.OK, v(caps(dvP5 = true), "Show.S01E01.2160p.NF.WEB-DL.DDP5.1.Atmos.DV.H.265-FLUX"))

    @Test fun dvWithHdr10LayerNotHidden() =
        assertEquals(Verdict.OK, v(caps(), "Movie.2160p.WEB-DL.DV.HDR10.HEVC"))

    @Test fun remuxDvIsProfile7NotHidden() =
        assertEquals(Verdict.OK, v(caps(), "Movie.2160p.UHD.BluRay.REMUX.DV.HEVC.TrueHD.7.1.Atmos"))

    @Test fun uhdHiddenWhenDecoderStopsAt1080() =
        assertEquals(Verdict.HIDE, v(caps(hevc10 = hw1080), "Movie.2160p.WEB-DL.HDR10.HEVC"))

    @Test fun av1HiddenWithoutDecoder() = assertEquals(Verdict.HIDE, v(caps(), "Movie.1080p.WEB-DL.AV1"))

    @Test fun softwareTenBitLowered() =
        assertEquals(Verdict.LOWER, v(caps(hevc10 = VideoCodec(Level.SOFTWARE, 3840, 2160, 30, true)), "Movie.1080p.x265.10bit"))

    @Test fun hdrOnSdrScreenLowered() = assertEquals(Verdict.LOWER, v(caps(hdr = false), "Movie.2160p.HDR10.HEVC"))

    @Test fun truehdWithoutDecoderLowered() =
        assertEquals(Verdict.LOWER, v(caps(truehd = Audio.NONE), "Movie.1080p.BluRay.x264.TrueHD.7.1"))

    @Test fun a1080pFileFromA4kDiscIsNotLowered() =
        assertEquals(Verdict.OK, v(caps(screenHeight = 1080), "Movie.1080p.UHD.BluRay.HDR10.HEVC.DDP5.1"))
}
