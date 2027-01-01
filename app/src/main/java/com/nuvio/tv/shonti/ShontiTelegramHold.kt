package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream

/**
 * Next episode, automatic pick only (owner rule 2026-12-13: debrid, free, then Telegram). Telegram answers the search
 * first, so when the short selection timer (3 s by default) ran out it was often the only source there and was
 * played although debrid was still searching. While [active], Telegram files are left out of the pick.
 * An episode watched from Telegram goes on from Telegram: nothing is held or moved then.
 */
class ShontiTelegramHold(private val watchingTelegram: Boolean, instantPick: Boolean) {
    /** Off from the start for the "instant" timer: that viewer asked for the first source that answers. */
    var active: Boolean = !watchingTelegram && !instantPick
        private set

    fun release() {
        active = false
    }

    /** What may be picked now. */
    fun ready(groups: List<AddonStreams>): List<AddonStreams> =
        if (!active) groups else groups.mapNotNull { group ->
            val others = group.streams.filterNot(ShontiSourceTiers::isTelegram)
            when {
                others.size == group.streams.size -> group
                others.isEmpty() -> null
                else -> group.copy(streams = others)
            }
        }

    /** True when Telegram files were found and are being held back, so waiting for the other sources makes sense. */
    fun isHoldingBack(groups: List<AddonStreams>?): Boolean =
        active && groups.orEmpty().any { group -> group.streams.any(ShontiSourceTiers::isTelegram) }

    /** Telegram after everything else, also when a Telegram add-on is installed above the debrid one. */
    fun order(streams: List<Stream>): List<Stream> {
        if (watchingTelegram) return streams
        val (telegram, others) = streams.partition(ShontiSourceTiers::isTelegram)
        return others + telegram
    }

    companion object {
        /** How long the other sources get after the selection timer when only Telegram has answered. */
        const val EXTRA_WAIT_MS = 15_000L
    }
}
