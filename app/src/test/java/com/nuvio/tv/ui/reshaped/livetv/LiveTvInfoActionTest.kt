package com.nuvio.tv.ui.reshaped.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTvInfoActionTest {
    @Test
    fun `the arrows follow the row as it is drawn and stop at its ends`() {
        assertEquals(1, LiveTvInfoAction.move(0, 3, right = true, rtl = false))
        assertEquals(0, LiveTvInfoAction.move(1, 3, right = false, rtl = false))
        assertEquals(1, LiveTvInfoAction.move(0, 3, right = false, rtl = true))
        assertEquals(0, LiveTvInfoAction.move(0, 3, right = true, rtl = true))
        assertEquals(2, LiveTvInfoAction.move(2, 3, right = true, rtl = false))
        assertEquals(0, LiveTvInfoAction.move(0, 1, right = true, rtl = false))
    }
}
