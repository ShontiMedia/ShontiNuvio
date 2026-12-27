package com.nuvio.tv.reshaped.livetv

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvLauncherRecentsPendingTest {

    @After
    fun tearDown() {
        LiveTvLauncherRecents.takePending()
    }

    @Test
    fun `a channel picked on Home says so once`() {
        LiveTvLauncherRecents.playFromHome("http://a")
        assertEquals("http://a", LiveTvLauncherRecents.pendingPlayUrl.value)
        assertTrue(LiveTvLauncherRecents.takePending())
        assertNull(LiveTvLauncherRecents.pendingPlayUrl.value)
        assertFalse(LiveTvLauncherRecents.takePending())
    }

    @Test
    fun `a channel picked on the Android launcher row does not come from Home`() {
        LiveTvLauncherRecents.pendingPlayUrl.value = "http://b"
        assertFalse(LiveTvLauncherRecents.takePending())
        assertNull(LiveTvLauncherRecents.pendingPlayUrl.value)
    }
}
