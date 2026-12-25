package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiLiveDubSyncTest {
    @Test
    fun `a copy far ahead makes the voice wait and leaves the picture alone`() {
        assertEquals(2_000L, ShontiLiveDubSync.voiceDelayMs(6_000L, 0))
        assertEquals(0L, ShontiLiveDubSync.pictureHoldMs(6_000L, 0))
    }

    @Test
    fun `a copy next to the picture holds the picture and not the voice`() {
        assertEquals(0L, ShontiLiveDubSync.voiceDelayMs(1_000L, 0))
        assertEquals(3_000L, ShontiLiveDubSync.pictureHoldMs(1_000L, 0))
        assertEquals("close enough", 0L, ShontiLiveDubSync.pictureHoldMs(3_600L, 0))
    }

    @Test
    fun `the viewer's correction moves the voice later or earlier`() {
        assertEquals(4_000L, ShontiLiveDubSync.voiceDelayMs(6_000L, 2))
        assertEquals(1_000L, ShontiLiveDubSync.voiceDelayMs(6_000L, -1))
        assertEquals(1_000L, ShontiLiveDubSync.pictureHoldMs(6_000L, -3))
    }

    @Test
    fun `the lead survives the clock starting over and drops nonsense`() {
        assertEquals(6_000L, ShontiLiveDubSync.lead(106_000L, 100_000L))
        assertEquals(6_000L, ShontiLiveDubSync.lead(5_000L, 95_443_717L - 1_000L))
        assertNull(ShontiLiveDubSync.lead(5_000_000L, 100_000L))
    }

    @Test
    fun `one reading is not enough`() {
        assertFalse(ShontiLiveDubSync.isSteady(null, 6_000L))
        assertFalse(ShontiLiveDubSync.isSteady(2_000L, 6_000L))
        assertTrue(ShontiLiveDubSync.isSteady(5_800L, 6_000L))
    }

    @Test
    fun `waits and holds have a limit`() {
        assertEquals(20_000L, ShontiLiveDubSync.voiceDelayMs(60_000L, 0))
        assertEquals(12_000L, ShontiLiveDubSync.pictureHoldMs(-20_000L, 0))
    }
}
