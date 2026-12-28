package com.nuvio.tv.ui.screens.home

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiHomeStripEnterTest {
    @After fun reset() = set(available = false, belowMenu = false)

    private fun set(available: Boolean, belowMenu: Boolean) {
        ShontiHomeStrip.available = available
        ShontiHomeStrip.belowMenu = belowMenu
        ShontiHomeStrip.entered = false
    }

    @Test fun downEntersOnlyAStripBelowTheMenu() {
        set(available = true, belowMenu = true)
        assertTrue(ShontiHomeStrip.enterFromAbove())
        assertTrue(ShontiHomeStrip.entered)

        set(available = true, belowMenu = false)
        assertFalse(ShontiHomeStrip.enterFromAbove())
        assertFalse(ShontiHomeStrip.entered)
    }

    @Test fun downGoesToThePageWhenTheStripHasNoButtons() {
        set(available = false, belowMenu = true)
        assertFalse(ShontiHomeStrip.enterFromAbove())
        assertEquals(false, ShontiHomeStrip.entered)
    }
}
