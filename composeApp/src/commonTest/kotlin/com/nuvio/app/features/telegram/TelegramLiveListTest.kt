package com.nuvio.app.features.telegram

import com.nuvio.app.features.telegram.live.TelegramLive.State
import com.nuvio.app.features.telegram.live.TelegramLiveList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelegramLiveListTest {
    private val minute = 60_000L
    private val start = 1_000 * minute

    private fun chat(id: Long, isChannel: Boolean = true, title: String = "chat $id") =
        TelegramLiveList.Entry(id, title, isChannel)

    private fun listOfChats(vararg chats: TelegramLiveList.Entry) = TelegramLiveList().withChats(chats.toList())

    @Test
    fun firstCheckAsksPickedOnesThenChannelsThenGroups() {
        val plan = listOfChats(chat(1, isChannel = false), chat(2), chat(3)).plan(setOf(3L), start, force = false)
        assertEquals(listOf(3L), plan.first)
        assertEquals(listOf(2L, 1L), plan.rest)
    }

    @Test
    fun comingBackAsksOnlyAboutTheBroadcastsOnScreen() {
        val list = listOfChats(chat(1), chat(2), chat(3))
            .withState(1, State.Live, start).withState(2, State.Offline, start).withState(3, State.Offline, start)
        val soon = list.plan(emptySet(), start + minute / 2, force = false)
        assertTrue(soon.first.isEmpty() && soon.rest.isEmpty())
        val later = list.plan(emptySet(), start + 5 * minute, force = false)
        assertEquals(listOf(1L), later.first)
        assertTrue(later.rest.isEmpty())
        assertEquals(listOf(2L, 3L), list.plan(emptySet(), start + 11 * minute, force = false).rest)
        assertEquals(listOf(2L, 3L), list.plan(emptySet(), start + 2 * minute, force = true).rest)
    }

    @Test
    fun theListSurvivesAnAppRestart() {
        val list = listOfChats(chat(1, title = "ערוץ \"ספורט\""), chat(2, isChannel = false)).withState(1, State.Live, start)
        assertEquals(list, TelegramLiveList.fromJson(list.toJson()))
        assertNull(TelegramLiveList.fromJson("{\"entries\":[{"))
    }

    @Test
    fun newChatsJoinLeftOnesGoAndKnownStatesStay() {
        val list = listOfChats(chat(1), chat(2)).withState(2, State.Live, start)
            .withChats(listOf(chat(3), chat(2, title = "new name")))
        assertEquals(listOf(3L, 2L), list.entries.map { it.chatId })
        assertEquals(State.Live, list.entry(2)?.state)
        assertEquals("new name", list.entry(2)?.title)
    }

    @Test
    fun withoutAnAnswerABroadcastStaysForAWhileNotForGood() {
        val list = listOfChats(chat(1)).withState(1, State.Live, start)
        assertEquals(State.Live, list.withoutAnswer(1, start + 5 * minute).entry(1)?.state)
        assertEquals(State.Offline, list.withoutAnswer(1, start + 61 * minute).entry(1)?.state)
    }
}
