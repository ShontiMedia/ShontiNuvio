package com.nuvio.tv.shonti.device

import com.nuvio.tv.shonti.ShontiLang
import android.content.Context
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Audio
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Level

/**
 * ShontiNuvio smart filter (owner 2026-12-12): every device sees only the sources it can play.
 * Reads the release name (resolution, codec, 10-bit, Dolby Vision / HDR, audio) and compares it with
 * [ShontiDeviceCaps] (decoders + display + format test):
 *
 *  - HIDE: this device can't play it at all: no decoder for the codec, no decoder that takes 4K for a 4K
 *    release, or Dolby Vision profile 5 (DV without an HDR10 layer) without a profile 5 decoder, which
 *    plays with green/purple colours.
 *  - LOWER: plays, but badly: only a software decoder for 4K / 10-bit / AV1, 4K on a screen without a 4K mode,
 *    HDR on a screen without HDR,
 *    or an audio format the device can neither pass through nor decode. Moved to the end of its add-on's
 *    list with a "כבד למכשיר" badge.
 *
 * Never hides everything: when nothing would be left, all sources stay (the bad ones last).
 * On by default; switch on the Shonti settings page.
 */
object ShontiDeviceFilter {

    enum class Verdict { OK, LOWER, HIDE }

    data class Info(
        val uhd: Boolean,
        val hevc: Boolean,
        val av1: Boolean,
        val avc: Boolean,
        val tenBit: Boolean,
        val dv: Boolean,
        val hdr10: Boolean,
        val hdr10Plus: Boolean,
        val hlg: Boolean,
        val remux: Boolean,
        val truehd: Boolean,
        val dts: Boolean,
    ) {
        val anyHdr: Boolean get() = dv || hdr10 || hdr10Plus || hlg
        /** DV with no HDR10 layer named and not a Blu-ray remux (those are profile 7 with an HDR10 base). */
        val dvOnly: Boolean get() = dv && !hdr10 && !hdr10Plus && !remux
    }

    private val UHD = Regex("""(?i)2160p""")
    // "1080p.UHD.BluRay" is a 1080p file ripped from a 4K disc: these words count only when no size is written.
    private val UHD_WORD = Regex("""(?i)(\b4k\b|\buhd\b)""")
    private val BELOW_UHD = Regex("""(?i)(1080[pi]|720p)""")
    private val HEVC = Regex("""(?i)(\bhevc\b|\bx\.?265\b|\bh\.?265\b)""")
    private val AV1 = Regex("""(?i)\bav1\b""")
    private val AVC = Regex("""(?i)(\bavc\b|\bx\.?264\b|\bh\.?264\b)""")
    private val TEN_BIT = Regex("""(?i)(10[\s._-]?bit|\bhi10p?\b|\bmain[\s._-]?10\b)""")
    private val DV = Regex("""(?i)(\bdv\b|\bdovi\b|dolby[\s._-]?vision)""")
    private val HDR10_PLUS = Regex("""(?i)hdr[\s._-]?10(\+|plus)""")
    private val HDR10 = Regex("""(?i)\bhdr(10)?\b""")
    private val HLG = Regex("""(?i)\bhlg\b""")
    private val REMUX = Regex("""(?i)(remux|blu-?ray|\bbdmv\b|\bbd\b|\bcomplete[\s._-]?uhd\b)""")
    private val TRUEHD = Regex("""(?i)true[\s._-]?hd""")
    private val DTS = Regex("""(?i)\bdts""")

    fun parse(stream: Stream): Info {
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename)
            .joinToString(" ")
        return Info(
            uhd = UHD.containsMatchIn(text) || (UHD_WORD.containsMatchIn(text) && !BELOW_UHD.containsMatchIn(text)),
            hevc = HEVC.containsMatchIn(text),
            av1 = AV1.containsMatchIn(text),
            avc = AVC.containsMatchIn(text),
            tenBit = TEN_BIT.containsMatchIn(text),
            dv = DV.containsMatchIn(text),
            hdr10 = HDR10.containsMatchIn(text),
            hdr10Plus = HDR10_PLUS.containsMatchIn(text),
            hlg = HLG.containsMatchIn(text),
            remux = REMUX.containsMatchIn(text),
            truehd = TRUEHD.containsMatchIn(text),
            dts = DTS.containsMatchIn(text),
        )
    }

    fun verdict(caps: ShontiDeviceCaps.Caps, info: Info): Verdict {
        var result = Verdict.OK
        fun lower() { if (result == Verdict.OK) result = Verdict.LOWER }

        // Video codec. HDR / DV / 10-bit without a named codec is HEVC in practice.
        val codec = when {
            info.av1 -> caps.av1
            info.hevc || ((info.anyHdr || info.tenBit) && !info.avc) ->
                if (info.tenBit || info.anyHdr) caps.hevc10 else caps.hevc
            info.avc -> caps.avc
            else -> null
        }
        if (codec != null) {
            if (codec.level == Level.NONE) return Verdict.HIDE
            if (info.uhd && !codec.uhd && codec.maxHeight in 1 until 2160) return Verdict.HIDE
            if (codec.level == Level.SOFTWARE && (info.uhd || info.tenBit || info.anyHdr || info.av1)) lower()
        }

        // Dolby Vision profile 5 has no HDR10 layer: without a profile 5 decoder the colours come out wrong.
        if (info.dvOnly && !caps.dvP5) return Verdict.HIDE

        // 4K on a screen that has no 4K mode (Full HD TV): the box downloads 4x the data and scales it down.
        // Lowered with the badge (not hidden: some players still prefer the better source).
        if (info.uhd && caps.displayMaxHeight in 1 until 2000) lower()

        // HDR on a screen that reports no HDR: washed-out or tone-mapped picture.
        if (info.anyHdr && caps.hdrKnown && !caps.displayHdr && !(info.hlg && caps.displayHlg)) lower()

        // Audio the device can neither pass through nor decode.
        if (info.truehd && caps.truehd == Audio.NONE) lower()
        if (info.dts && !info.truehd && caps.dts == Audio.NONE) lower()
        return result
    }

    // ---- settings ----

    private const val PREFS = "shonti_streams"
    private const val KEY_ENABLED = "device_filter"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        enabledCache = on
    }

    @Volatile private var enabledCache: Boolean? = null
    @Volatile private var capsCache: ShontiDeviceCaps.Caps? = null

    /** Hides and lowers sources per add-on, keeping each add-on's own order otherwise. */
    fun apply(context: Context, groups: List<AddonStreams>): List<AddonStreams> {
        val on = isEnabled(context).also { enabledCache = it }
        if (!on || groups.isEmpty()) return groups
        val caps = runCatching { ShontiDeviceCaps.get(context) }.getOrNull() ?: return groups
        capsCache = caps
        val verdicts = groups.map { g -> g.streams.map { verdict(caps, parse(it)) } }
        val anyLeft = verdicts.any { v -> v.any { it != Verdict.HIDE } }
        return groups.mapIndexedNotNull { gi, group ->
            val v = verdicts[gi]
            if (v.all { it == Verdict.OK }) return@mapIndexedNotNull group
            val ok = group.streams.filterIndexed { i, _ -> v[i] == Verdict.OK }
            val low = group.streams.filterIndexed { i, _ -> v[i] == Verdict.LOWER }
            val hidden = group.streams.filterIndexed { i, _ -> v[i] == Verdict.HIDE }
            val kept = if (anyLeft) ok + low else ok + low + hidden
            if (kept.isEmpty() && group.streams.isNotEmpty()) null else group.copy(streams = kept)
        }
    }

    private val BADGE_HE = StreamBadge(
        name = "כבד למכשיר",
        tagColor = "#B45309",
        tagStyle = "filled",
        textColor = "#FFFFFF",
    )
    private val BADGE_EN = BADGE_HE.copy(name = "Heavy for this device")
    private val BADGE get() = if (ShontiLang.isHebrew) BADGE_HE else BADGE_EN

    /** True when this device plays [stream] without trouble (whether or not the filter setting is on). */
    fun fits(context: Context, stream: Stream): Boolean {
        val caps = runCatching { ShontiDeviceCaps.get(context) }.getOrNull() ?: return true
        return verdict(caps, parse(stream)) == Verdict.OK
    }

    /** Tallest picture the connected screen shows (1080 on a Full HD TV), 0 when unknown. */
    fun screenLines(context: Context): Int =
        runCatching { ShontiDeviceCaps.get(context).displayMaxHeight }.getOrDefault(0)

    /** Adds the "כבד למכשיר" badge to a source this device plays badly (render time, no context needed). */
    fun badge(stream: Stream): Stream {
        if (enabledCache != true) return stream
        val caps = capsCache ?: return stream
        if (stream.badges.any { it.name == BADGE.name }) return stream
        return if (verdict(caps, parse(stream)) == Verdict.OK) stream else stream.copy(badges = stream.badges + BADGE)
    }
}
