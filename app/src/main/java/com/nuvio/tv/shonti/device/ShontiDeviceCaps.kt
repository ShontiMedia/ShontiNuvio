package com.nuvio.tv.shonti.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.AudioCapabilities

/**
 * ShontiNuvio (owner 2026-12-12, idea from ARVIO's "Video and audio support" dialog): what this device
 * reports it can play. Read from the platform decoders (MediaCodecList), the display's HDR types and the
 * audio route's passthrough encodings, then corrected by the format test results (a clip that really
 * failed or really played wins over what the decoder list claims).
 *
 * Used by the dialog on the Shonti settings page and by [ShontiDeviceFilter] to hide or lower sources
 * this device can't play.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object ShontiDeviceCaps {

    enum class Level { HARDWARE, SOFTWARE, NONE }

    enum class Audio { PASSTHROUGH, DECODED, NONE }

    data class VideoCodec(
        val level: Level,
        /** Largest frame the best decoder takes, e.g. 3840x2160; 0 when none. */
        val maxWidth: Int = 0,
        val maxHeight: Int = 0,
        /** Frame rate the best decoder reaches at that size. */
        val maxFps: Int = 0,
        /** True when a decoder at [level] takes 3840x2160. */
        val uhd: Boolean = false,
    )

    data class Caps(
        val hdrKnown: Boolean,
        val displayDv: Boolean,
        val displayHdr10: Boolean,
        val displayHdr10Plus: Boolean,
        val displayHlg: Boolean,
        val dvP5: Boolean,
        val dvP7: Boolean,
        val dvP8: Boolean,
        val avc: VideoCodec,
        val hevc: VideoCodec,
        val hevc10: VideoCodec,
        val av1: VideoCodec,
        val aac: Audio,
        val ac3: Audio,
        val eac3: Audio,
        val atmos: Audio,
        val dts: Audio,
        val truehd: Audio,
        /** Tallest mode the connected screen offers (1080 on a Full HD TV); 0 when unknown. */
        val displayMaxHeight: Int = 0,
    ) {
        val displayHdr: Boolean get() = displayDv || displayHdr10 || displayHdr10Plus
    }

    @Volatile private var cached: Caps? = null

    /** Cached for the process; [refresh] after a format test or when the HDMI route changes. */
    fun get(context: Context): Caps = cached ?: read(context.applicationContext).also { cached = it }

    fun refresh(context: Context): Caps = read(context.applicationContext).also { cached = it }

    private fun read(context: Context): Caps {
        val decoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        }.getOrDefault(emptyList())
        val hdr = displayHdrTypes(context)
        val dv = dvProfiles(decoders)
        val tests = ShontiFormatTest.savedResults(context)
        fun video(key: String, mime: String, profile: Int?): VideoCodec =
            ShontiFormatTest.correct(videoCodec(decoders, mime, profile), tests[key])
        val passthrough = runCatching {
            @Suppress("DEPRECATION")
            AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        }.getOrNull()
        fun audio(key: String, mime: String, encoding: Int): Audio {
            val base = when {
                passthrough?.supportsEncoding(encoding) == true -> Audio.PASSTHROUGH
                decoders.any { d -> d.supportedTypes.any { it.equals(mime, true) } } -> Audio.DECODED
                ffmpegDecodes(mime) -> Audio.DECODED
                else -> Audio.NONE
            }
            return ShontiFormatTest.correct(base, tests[key])
        }
        return Caps(
            hdrKnown = hdr != null,
            displayDv = hdr?.contains(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) == true,
            displayHdr10 = hdr?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true,
            displayHdr10Plus = hdr?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS) == true,
            displayHlg = hdr?.contains(Display.HdrCapabilities.HDR_TYPE_HLG) == true,
            dvP5 = dv.first,
            dvP7 = dv.second,
            dvP8 = dv.third,
            avc = video("avc", "video/avc", null),
            hevc = video("hevc", "video/hevc", null),
            hevc10 = video("hevc10", "video/hevc", CodecProfileLevel.HEVCProfileMain10),
            av1 = video("av1", "video/av01", null),
            aac = audio("aac", "audio/mp4a-latm", C.ENCODING_AAC_LC),
            ac3 = audio("ac3", "audio/ac3", C.ENCODING_AC3),
            eac3 = audio("eac3", "audio/eac3", C.ENCODING_E_AC3),
            atmos = run {
                val joc = passthrough?.supportsEncoding(C.ENCODING_E_AC3_JOC) == true
                if (joc) Audio.PASSTHROUGH else Audio.NONE
            },
            dts = audio("dts", "audio/vnd.dts", C.ENCODING_DTS),
            truehd = audio("truehd", "audio/true-hd", C.ENCODING_DOLBY_TRUEHD),
            displayMaxHeight = displayMaxHeight(context),
        )
    }

    private fun displayMaxHeight(context: Context): Int = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return@runCatching 0
        display.supportedModes.maxOfOrNull { minOf(it.physicalWidth, it.physicalHeight) } ?: 0
    }.getOrDefault(0)

    private fun displayHdrTypes(context: Context): Set<Int>? = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return@runCatching null
        val types = if (Build.VERSION.SDK_INT >= 34) {
            display.mode.supportedHdrTypes
        } else {
            @Suppress("DEPRECATION")
            display.hdrCapabilities?.supportedHdrTypes
        }
        types?.toSet()
    }.getOrNull()

    private fun dvProfiles(decoders: List<MediaCodecInfo>): Triple<Boolean, Boolean, Boolean> {
        var p5 = false
        var p7 = false
        var p8 = false
        decoders.forEach { info ->
            if (info.supportedTypes.none { it.equals("video/dolby-vision", true) }) return@forEach
            val levels = runCatching { info.getCapabilitiesForType("video/dolby-vision").profileLevels }
                .getOrNull() ?: return@forEach
            levels.forEach {
                when (it.profile) {
                    CodecProfileLevel.DolbyVisionProfileDvheStn -> p5 = true
                    CodecProfileLevel.DolbyVisionProfileDvheDtb -> p7 = true
                    CodecProfileLevel.DolbyVisionProfileDvheSt -> p8 = true
                }
            }
        }
        return Triple(p5, p7, p8)
    }

    private fun isHardware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("c2.google.") ||
            n.contains(".sw.") || n.endsWith(".sw"))
    }

    private fun videoCodec(decoders: List<MediaCodecInfo>, mime: String, profile: Int?): VideoCodec {
        var best = VideoCodec(Level.NONE)
        decoders.forEach { info ->
            if (info.supportedTypes.none { it.equals(mime, true) }) return@forEach
            val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return@forEach
            if (profile != null && caps.profileLevels.none { it.profile == profile }) return@forEach
            val video = caps.videoCapabilities ?: return@forEach
            val level = if (isHardware(info)) Level.HARDWARE else Level.SOFTWARE
            val uhd = runCatching { video.isSizeSupported(3840, 2160) }.getOrDefault(false)
            val w = video.supportedWidths.upper
            val h = runCatching { video.getSupportedHeightsFor(w).upper }.getOrDefault(video.supportedHeights.upper)
            val (fw, fh) = if (uhd) 3840 to 2160 else w to h
            val fps = runCatching { video.getSupportedFrameRatesFor(fw, fh).upper.toInt() }.getOrDefault(0)
                .coerceAtMost(240)
            val candidate = VideoCodec(level, fw, fh, fps, uhd)
            if (better(candidate, best)) best = candidate
        }
        return best
    }

    private fun better(a: VideoCodec, b: VideoCodec): Boolean {
        if (b.level == Level.NONE) return a.level != Level.NONE
        if (a.level != b.level) return a.level == Level.HARDWARE
        return a.maxWidth * a.maxHeight > b.maxWidth * b.maxHeight
    }

    private fun ffmpegDecodes(mime: String): Boolean = runCatching {
        androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() &&
            androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(mime)
    }.getOrDefault(false)
}
