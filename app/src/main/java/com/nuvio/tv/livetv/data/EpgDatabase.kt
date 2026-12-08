package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio Sports port: NuvioTVLauncher keeps its IPTV guide in this database, and Sports reads it to find games
 * on the user's channels. ShontiNuvio's Sports page (phase 1) does not read a guide, so this one is always empty:
 * same calls, no listings.
 */
@Singleton
class EpgDatabase @Inject constructor() {
    /** Goes up whenever listings change (never, here). */
    @Volatile var changes: Long = 1L

    fun revision(): Long = 0L

    @Suppress("UNUSED_PARAMETER")
    fun range(
        fromMs: Long,
        toMs: Long,
        onlyChannel: String? = null,
        light: Boolean = false,
        channels: Collection<String>? = null,
        checkpoint: (() -> Unit)? = null
    ): Map<String, List<EpgProgram>> = emptyMap()

    @Suppress("UNUSED_PARAMETER")
    fun nowNext(
        atMs: Long,
        channels: Collection<String>? = null,
        reusableChannels: Collection<String> = emptyList(),
        reuse: Map<String, List<EpgProgram>> = emptyMap(),
        reuseRevision: Long = -1,
        checkpoint: (() -> Unit)? = null
    ): Map<String, List<EpgProgram>> = emptyMap()

    @Suppress("UNUSED_PARAMETER")
    fun scanListingsGrouped(
        fromMs: Long,
        toMs: Long,
        minStopMs: Long,
        onRow: (channels: List<String>, start: Long, stop: Long, title: String, descr: String?, cat: String?) -> Unit
    ) = Unit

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
