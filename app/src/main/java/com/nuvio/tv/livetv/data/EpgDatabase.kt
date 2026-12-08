package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.reshaped.livetv.LiveTvProgramme
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio Sports port: NuvioTVLauncher keeps its IPTV guide in a database that Sports reads to find games on
 * the user's channels. Here the guide is ShontiNuvio's Live TV guide, already in memory: this answers the same
 * calls from it. Channels are Sports channel keys ([ShontiLiveTvBridge]); listings are read by each channel's
 * guide key, so HD, SD and backup copies of a channel share one guide entry. Times are real (epoch) times.
 */
@Singleton
class EpgDatabase @Inject constructor() {
    private val live = com.nuvio.tv.reshaped.livetv.LiveTvRepository

    /** Goes up whenever listings (or the channels they belong to) change. */
    val changes: Long
        get() {
            val state = live.uiState.value
            return (state.guideVersion.toLong() shl 20) + (System.identityHashCode(state.shownChannels).toLong() and 0xFFFFF) + 1
        }

    fun revision(): Long = changes

    private fun EpgProgram(p: LiveTvProgramme) = EpgProgram(p.startEpochMs, p.stopEpochMs, p.title, p.description)

    /** Sports channel keys to their guide keys (only channels the guide has listings for). */
    private fun guideKeys(channels: Collection<String>?): Map<String, String> {
        val all = ShontiLiveTvBridge.all()
        if (channels == null) return allGuideKeys(all)
        val out = HashMap<String, String>(channels.size * 2)
        for (k in channels) all[k]?.guideKey?.takeIf { it.isNotEmpty() }?.let { out[k] = it }
        return out
    }

    // Every channel's guide key, and the channels sharing each guide entry: worked out once per channel list.
    @Volatile private var keysFor: Map<String, com.nuvio.tv.reshaped.livetv.LiveTvChannel>? = null
    @Volatile private var keysCache: Map<String, String> = emptyMap()
    @Volatile private var byGuideCache: Map<String, List<String>> = emptyMap()

    private fun allGuideKeys(all: Map<String, com.nuvio.tv.reshaped.livetv.LiveTvChannel>): Map<String, String> {
        if (keysFor !== all) synchronized(this) {
            if (keysFor !== all) {
                val out = HashMap<String, String>(all.size * 2)
                for ((k, c) in all) c.guideKey.takeIf { it.isNotEmpty() }?.let { out[k] = it }
                val byGuide = HashMap<String, MutableList<String>>()
                for ((ch, gk) in out) byGuide.getOrPut(gk) { ArrayList(2) } += ch
                keysCache = out
                byGuideCache = byGuide
                keysFor = all
            }
        }
        return keysCache
    }

    private fun channelsByGuideKey(): Map<String, List<String>> {
        allGuideKeys(ShontiLiveTvBridge.all())
        return byGuideCache
    }

    /**
     * The first show in [list] (sorted by start, one at a time) still on at or after [fromMs] when [byStop],
     * or starting at or after it otherwise: found by halving instead of walking the whole day.
     */
    private fun firstIndex(list: List<LiveTvProgramme>, fromMs: Long, byStop: Boolean): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].startEpochMs < fromMs) lo = mid + 1 else hi = mid
        }
        if (byStop) while (lo > 0 && list[lo - 1].stopEpochMs > fromMs) lo--
        return lo
    }

    fun range(
        fromMs: Long,
        toMs: Long,
        onlyChannel: String? = null,
        @Suppress("UNUSED_PARAMETER") light: Boolean = false,
        channels: Collection<String>? = null,
        checkpoint: (() -> Unit)? = null
    ): Map<String, List<EpgProgram>> {
        val schedule = live.guideSnapshot()
        val keys = guideKeys(onlyChannel?.let { listOf(it) } ?: channels)
        val out = HashMap<String, List<EpgProgram>>()
        for ((ch, gk) in keys) {
            checkpoint?.invoke()
            val list = schedule[gk] ?: continue
            var i = firstIndex(list, fromMs, byStop = true)
            val shows = ArrayList<EpgProgram>()
            while (i < list.size && list[i].startEpochMs < toMs) {
                val p = list[i++]
                if (p.stopEpochMs > fromMs) shows.add(EpgProgram(p))
            }
            if (shows.isNotEmpty()) out[ch] = shows
        }
        return out
    }

    @Suppress("UNUSED_PARAMETER")
    fun nowNext(
        atMs: Long,
        channels: Collection<String>? = null,
        reusableChannels: Collection<String> = emptyList(),
        reuse: Map<String, List<EpgProgram>> = emptyMap(),
        reuseRevision: Long = -1,
        checkpoint: (() -> Unit)? = null
    ): Map<String, List<EpgProgram>> {
        val schedule = live.guideSnapshot()
        val out = HashMap<String, List<EpgProgram>>()
        for ((ch, gk) in guideKeys(channels)) {
            checkpoint?.invoke()
            val list = schedule[gk] ?: continue
            var i = firstIndex(list, atMs, byStop = true)
            while (i < list.size && list[i].stopEpochMs <= atMs) i++
            if (i >= list.size) continue
            out[ch] = if (i + 1 < list.size) listOf(EpgProgram(list[i]), EpgProgram(list[i + 1])) else listOf(EpgProgram(list[i]))
        }
        return out
    }

    /** Shows starting in [fromMs, toMs) and still on after [minStopMs], once per guide entry with every channel using it. */
    fun scanListingsGrouped(
        fromMs: Long,
        toMs: Long,
        minStopMs: Long,
        onRow: (channels: List<String>, start: Long, stop: Long, title: String, descr: String?, cat: String?) -> Unit
    ) {
        val schedule = live.guideSnapshot()
        for ((gk, chans) in channelsByGuideKey()) {
            val list = schedule[gk] ?: continue
            var i = firstIndex(list, fromMs, byStop = false)
            while (i < list.size) {
                val p = list[i++]
                if (p.startEpochMs >= toMs) break
                if (p.stopEpochMs <= minStopMs) continue
                onRow(chans, p.startEpochMs, p.stopEpochMs, p.title, p.description, null)
            }
        }
    }

    /** No separate sports table here: the matcher reads the guide itself ([scanListingsGrouped]). */
    @Suppress("UNUSED_PARAMETER")
    fun scanSportsRows(
        fromMs: Long,
        toMs: Long,
        minStopMs: Long,
        onRow: (ch: String, start: Long, stop: Long, title: String, descr: String?, cat: String?, nt: String, nd: String) -> Unit
    ) = Unit

    class SportsRowsInfo(
        val stamp: String, val rev: Long, val fromMs: Long, val toMs: Long, val rows: Int,
        val formatVersion: Int, val textBytes: Long, val wordCount: Int, val wordTextBytes: Long
    )

    fun sportsRowsInfo(): SportsRowsInfo? = null

    fun sportsRowsWords(): Set<String> = emptySet()

    /** Nothing is stored: [finish] reports that the table was not built. */
    inner class SportsRowsWriter internal constructor() {
        var rows = 0

        @Suppress("UNUSED_PARAMETER")
        fun add(ch: String, start: Long, stop: Long, title: String, descr: String?, cat: String?, nt: String, nd: String) {
            rows++
        }

        @Suppress("UNUSED_PARAMETER")
        fun finish(rev: Long, fromMs: Long, toMs: Long, words: Collection<String>): Boolean = false

        fun abort() = Unit
    }

    fun startSportsRows(): SportsRowsWriter = SportsRowsWriter()

    companion object {
        internal const val SPORTS_ROWS_FORMAT = 1
    }
}
