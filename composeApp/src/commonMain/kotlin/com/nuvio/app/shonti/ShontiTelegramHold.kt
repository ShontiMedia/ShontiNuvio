package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamItem

/**
 * Next episode, automatic pick only (owner rule 2026-12-13: debrid, free, then Telegram). Telegram answers the search
 * first, so when the short selection timer (3 s by default) ran out it was often the only source there and was
 * played although debrid was still searching. While [active], Telegram files are left out of the pick.
 * An episode watched from Telegram goes on from Telegram: nothing is held or moved then. Same as on TV.
 */
class ShontiTelegramHold(
    private val watchingTelegram: Boolean,
    instantPick: Boolean,
    /** Smart auto-play puts one Hebrew-dubbed Telegram file first (owner rule 2026-12-18), so that one is not held. */
    private val keepDubbed: Boolean,
) {
    /** Off from the start for the "instant" timer: that viewer asked for the first source that answers. */
    var active: Boolean = !watchingTelegram && !instantPick
        private set

    fun release() {
        active = false
    }

    private fun isHeld(stream: StreamItem): Boolean =
        active && ShontiSourceTiers.isTelegram(stream) && !(keepDubbed && ShontiSourceTiers.isDubbedTelegram(stream))

    /** What may be picked now. */
    fun ready(streams: List<StreamItem>): List<StreamItem> = if (!active) streams else streams.filterNot(::isHeld)

    /** True when Telegram files were found and are being held back, so waiting for the other sources makes sense. */
    fun isHoldingBack(streams: List<StreamItem>): Boolean = streams.any(::isHeld)

    /** Telegram after everything else, also when a Telegram add-on is installed above the debrid one. */
    fun order(streams: List<StreamItem>): List<StreamItem> {
        if (watchingTelegram) return streams
        val (telegram, others) = streams.partition(ShontiSourceTiers::isTelegram)
        return others + telegram
    }

    companion object {
        /** How long the other sources get after the selection timer when only Telegram has answered. */
        const val EXTRA_WAIT_MS = 15_000L
    }
}
