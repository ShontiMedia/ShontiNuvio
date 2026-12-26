package com.nuvio.tv.features.telegram

import com.nuvio.tv.features.telegram.live.TelegramLive.State
import com.nuvio.tv.features.telegram.live.TelegramLiveList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramLiveListTest {
    private val minute = 60_000L
    private val start = 1_000 * minute

    private fun chat(id: Long, isChannel: Boolean = true, title: String = "chat $id") =
        TelegramLiveList.Entry(id, title, isChannel)

    private fun listOfChats(vararg chats: TelegramLiveList.Entry) = TelegramLiveList().apply { setChats(chats.toList()) }

    @Test
    fun `first check asks picked ones first, then channels, then groups`() {
        val list = listOfChats(chat(1, isChannel = false), chat(2), chat(3))
        val plan = list.plan(picked = setOf(3L), nowMs = start, force = false)
        assertEquals(listOf(3L), plan.first)
        assertEquals(listOf(2L, 1L), plan.rest)
    }

    @Test
    fun `coming back asks only about the broadcasts on screen`() {
        val list = listOfChats(chat(1), chat(2), chat(3))
        list.setState(1, State.Live, start)
        list.setState(2, State.Offline, start)
        list.setState(3, State.Offline, start)

        val soon = list.plan(emptySet(), start + minute / 2, force = false)
        assertTrue(soon.first.isEmpty() && soon.rest.isEmpty())

        val later = list.plan(emptySet(), start + 5 * minute, force = false)
        assertEquals(listOf(1L), later.first)
        assertTrue(later.rest.isEmpty())

        assertEquals(listOf(2L, 3L), list.plan(emptySet(), start + 11 * minute, force = false).rest)
        assertEquals(listOf(2L, 3L), list.plan(emptySet(), start + 2 * minute, force = true).rest)
    }

    @Test
    fun `the list survives an app restart`() {
        val list = listOfChats(chat(1, title = "ערוץ \"ספורט\""), chat(2, isChannel = false))
        list.setState(1, State.Live, start)
        val next = TelegramLiveList().apply { readJson(list.toJson()) }
        assertEquals(list.entries(), next.entries())
    }

    @Test
    fun `an unreadable file changes nothing`() {
        val list = listOfChats(chat(1))
        list.readJson("{\"entries\":[{")
        assertEquals(1, list.entries().size)
    }

    @Test
    fun `new chats join, left ones go, and known states stay`() {
        val list = listOfChats(chat(1), chat(2))
        list.setState(2, State.Live, start)
        list.setChats(listOf(chat(3), chat(2, title = "new name")))
        assertEquals(listOf(3L, 2L), list.entries().map { it.chatId })
        assertEquals(State.Live, list.entry(2)?.state)
        assertEquals("new name", list.entry(2)?.title)
    }

    @Test
    fun `without an answer a broadcast stays for a while, not for good`() {
        val list = listOfChats(chat(1))
        list.setState(1, State.Live, start)
        list.setUnanswered(1, start + 5 * minute)
        assertEquals(State.Live, list.entry(1)?.state)
        list.setUnanswered(1, start + 61 * minute)
        assertEquals(State.Offline, list.entry(1)?.state)
    }
}
