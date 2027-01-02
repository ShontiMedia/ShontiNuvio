package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiTelegramHoldTest {
    private fun s(addon: String, name: String = addon) = Stream(
        name = name, title = "x", description = "", url = "https://x/$addon.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private val telegram = AddonStreams("Telegram", null, listOf(s("Telegram")))
    private val debrid = AddonStreams("Shonti Debrid", null, listOf(s("Shonti Debrid", "🏆 מאוחסן • 1080p • TB")))

    private fun hold(watchingTelegram: Boolean = false, instantPick: Boolean = false) =
        ShontiTelegramHold(watchingTelegram, instantPick)

    @Test fun telegramAloneIsNotPickedWhileOthersSearch() {
        val hold = hold()
        assertTrue(hold.ready(listOf(telegram)).isEmpty())
        assertTrue(hold.isHoldingBack(listOf(telegram)))
        assertEquals(listOf(debrid), hold.ready(listOf(telegram, debrid)))
    }

    @Test fun telegramIsUsedOnceReleased() {
        val hold = hold().apply { release() }
        assertEquals(listOf(telegram), hold.ready(listOf(telegram)))
        assertFalse(hold.isHoldingBack(listOf(telegram)))
    }

    @Test fun nothingToWaitForWithoutTelegram() {
        assertFalse(hold().isHoldingBack(null))
        assertFalse(hold().isHoldingBack(listOf(debrid)))
    }

    @Test fun anEpisodeFromTelegramGoesOnFromTelegram() {
        val hold = hold(watchingTelegram = true)
        assertEquals(listOf(telegram), hold.ready(listOf(telegram)))
        val streams = telegram.streams + debrid.streams
        assertEquals(streams, hold.order(streams))
    }

    @Test fun instantTimerTakesTheFirstAnswer() {
        assertEquals(listOf(telegram), hold(instantPick = true).ready(listOf(telegram)))
    }

    @Test fun telegramAddonInstalledFirstStillComesLast() {
        val addon = s("Stremiogram", "1080p")
        assertEquals(debrid.streams + addon, hold().order(listOf(addon) + debrid.streams))
    }
}
