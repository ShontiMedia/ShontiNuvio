package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveTvZapListTest {
    private fun channel(id: String, group: String?) =
        LiveTvChannel(id = id, name = "Channel $id", streamUrl = "http://tv.example/$id", group = group)

    private val channels = listOf(
        channel("c", "Israel"),
        channel("a", "Israel"),
        channel("b", "Israel"),
        channel("s1", "Sport"),
        channel("s2", "Sport"),
        channel("n", "News"),
    )

    private fun zap(from: String, step: Int, browsed: List<String> = emptyList(), all: List<LiveTvChannel> = channels) =
        liveTvZapNeighbour(all, browsed, from, step)?.id

    @Test
    fun followsTheListTheChannelWasPickedFrom() {
        val favourites = listOf("n", "a", "s2")
        assertEquals("s2", zap("a", 1, favourites))
        assertEquals("n", zap("a", -1, favourites))
    }

    @Test
    fun goesRoundAtBothEnds() {
        assertEquals("n", zap("s2", 1, listOf("n", "a", "s2")))
        assertEquals("s2", zap("n", -1, listOf("n", "a", "s2")))
    }

    @Test
    fun skipsChannelsThatAreGone() {
        assertEquals("b", zap("a", 1, listOf("a", "gone", "b")))
    }

    @Test
    fun staysInTheCategoryWhenTheListDoesNotHoldTheChannel() {
        assertEquals("b", zap("a", 1))
        assertEquals("c", zap("a", -1, listOf("s1", "s2")))
        assertEquals("b", zap("a", 1, listOf("a")))
    }

    @Test
    fun aChannelAloneInItsCategoryWalksAllChannels() {
        assertEquals("s1", zap("n", 1))
    }

    @Test
    fun nothingToGoTo() {
        assertNull(zap("unknown", 1))
        assertNull(zap("a", 1, all = listOf(channel("a", "Israel"))))
    }
}
