package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStallPolicyTest {
    // The first stalled sample still sees the cache move from the fresh state, hence + 1.
    private val ticksToStall = (LiveStallPolicy.STALL_MS / LiveStallPolicy.POLL_MS).toInt() + 1

    private fun run(state: LiveStallPolicy.State, n: Int, stalled: Boolean, cache: Double, now: Long): Pair<LiveStallPolicy.State, Int> {
        var s = state; var restarts = 0
        repeat(n) { val (ns, r) = LiveStallPolicy.step(s, stalled, cache, now); s = ns; if (r) restarts++ }
        return s to restarts
    }

    @Test fun restartsAfterTwelveSecondsWithoutData() {
        val (_, restarts) = run(LiveStallPolicy.State(), ticksToStall, true, 1.0, 100_000)
        assertEquals(1, restarts)
    }

    @Test fun noRestartWhileCacheGrows() {
        var s = LiveStallPolicy.State(); var restarts = 0
        repeat(ticksToStall * 3) { i ->
            val (ns, r) = LiveStallPolicy.step(s, true, i * 0.5, 100_000); s = ns; if (r) restarts++
        }
        assertEquals(0, restarts)
    }

    @Test fun playingResetsTheCount() {
        val (s1, _) = run(LiveStallPolicy.State(), ticksToStall - 2, true, 1.0, 100_000)
        val (s2, r) = LiveStallPolicy.step(s1, false, 1.0, 100_000)
        assertFalse(r); assertEquals(0, s2.ticks)
    }

    @Test fun atMostOncePerMinute() {
        val (s1, r1) = run(LiveStallPolicy.State(), ticksToStall, true, 1.0, 100_000)
        assertEquals(1, r1)
        val (_, r2) = run(s1, ticksToStall * 2, true, 1.0, 130_000)
        assertEquals(0, r2)
        val (_, r3) = run(s1, ticksToStall, true, 1.0, 161_000)
        assertTrue(r3 == 1)
    }
}
