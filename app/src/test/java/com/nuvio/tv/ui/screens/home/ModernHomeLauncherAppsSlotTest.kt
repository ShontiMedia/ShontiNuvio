package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.shonti.launcher.LauncherAppsSlot
import com.nuvio.tv.ui.reshaped.livetv.LIVE_NOW_ROW_KEY
import com.nuvio.tv.ui.util.StableList
import org.junit.Assert.assertEquals
import org.junit.Test

/** ShontiNuvio launcher mode: where "My apps" sits between the rows of the Modern Home. */
class ModernHomeLauncherAppsSlotTest {

    @Test
    fun `my apps comes right under continue watching`() {
        assertEquals(1, rows(MODERN_CONTINUE_WATCHING_ROW_KEY, "movies", "series").launcherAppsSlot())
    }

    @Test
    fun `my apps comes after upcoming and live now, as in the Netflix look`() {
        assertEquals(
            3,
            rows(MODERN_CONTINUE_WATCHING_ROW_KEY, MODERN_UPCOMING_ROW_KEY, LIVE_NOW_ROW_KEY, "movies").launcherAppsSlot()
        )
    }

    @Test
    fun `without continue watching the first row keeps the top`() {
        assertEquals(1, rows("movies", "series").launcherAppsSlot())
        assertEquals(2, rows("movies", LIVE_NOW_ROW_KEY, "series").launcherAppsSlot())
        assertEquals(1, rows("movies").launcherAppsSlot())
        assertEquals(0, rows().launcherAppsSlot())
    }

    @Test
    fun `list places and row indices match on both sides of my apps`() {
        val slot = LauncherAppsSlot(1)
        assertEquals(listOf(0, null, 1, 2), (0..3).map(slot::rowIndexAt))
        assertEquals(listOf(0, 2, 3), (0..2).map(slot::lazyIndexOf))
    }

    @Test
    fun `without my apps nothing shifts`() {
        val slot = LauncherAppsSlot(null)
        assertEquals(listOf<Int?>(0, 1, 2), (0..2).map(slot::rowIndexAt))
        assertEquals(listOf(0, 1, 2), (0..2).map(slot::lazyIndexOf))
    }

    private fun rows(vararg keys: String): List<HeroCarouselRow> = keys.map { key ->
        HeroCarouselRow(key = key, title = key, globalRowIndex = 0, items = StableList(emptyList()))
    }
}
