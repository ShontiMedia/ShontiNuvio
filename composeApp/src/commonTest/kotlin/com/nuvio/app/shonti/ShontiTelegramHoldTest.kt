package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShontiTelegramHoldTest {
    private fun s(name: String, addon: String, file: String? = null) =
        StreamItem(name = name, addonName = addon, addonId = addon, behaviorHints = StreamBehaviorHints(filename = file))

    private val telegram = s("Telegram", "Telegram")
    private val dubbed = s("1080p", "Stremiogram", file = "Show.S01E02.HebDub.1080p.mkv")
    private val debrid = s("🏆 מאוחסן • 1080p • TB", "Shonti Debrid")

    private fun hold(watchingTelegram: Boolean = false, instantPick: Boolean = false, keepDubbed: Boolean = false) =
        ShontiTelegramHold(watchingTelegram, instantPick, keepDubbed)

    @Test
    fun telegramAloneIsNotPickedWhileOthersSearch() {
        val hold = hold()
        assertTrue(hold.ready(listOf(telegram)).isEmpty())
        assertTrue(hold.isHoldingBack(listOf(telegram)))
        assertEquals(listOf(debrid), hold.ready(listOf(telegram, debrid)))
        hold.release()
        assertEquals(listOf(telegram), hold.ready(listOf(telegram)))
        assertFalse(hold.isHoldingBack(listOf(telegram)))
    }

    @Test
    fun watchingTelegramOrInstantTimerChangesNothing() {
        assertEquals(listOf(telegram), hold(watchingTelegram = true).ready(listOf(telegram)))
        assertEquals(listOf(telegram, debrid), hold(watchingTelegram = true).order(listOf(telegram, debrid)))
        assertEquals(listOf(telegram), hold(instantPick = true).ready(listOf(telegram)))
    }

    @Test
    fun smartAutoPlayKeepsTheDubbedFile() {
        assertEquals(listOf(dubbed), hold(keepDubbed = true).ready(listOf(telegram, dubbed)))
        assertTrue(hold().ready(listOf(telegram, dubbed)).isEmpty())
    }

    @Test
    fun telegramComesAfterDebrid() {
        assertEquals(listOf(debrid, telegram), hold().order(listOf(telegram, debrid)))
    }
}
