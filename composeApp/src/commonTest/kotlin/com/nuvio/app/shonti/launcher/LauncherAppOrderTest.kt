package com.nuvio.app.shonti.launcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LauncherAppOrderTest {
    private val installed = listOf(
        LauncherApp("yt", "YouTube"),
        LauncherApp("chrome", "chrome"),
        LauncherApp("clock", "Clock"),
        LauncherApp("chrome", "Chrome again"),
    )

    @Test
    fun unplacedAppsAreAToZAndListedOnce() {
        assertEquals(listOf("chrome", "clock", "yt"), arrangeLauncherApps(installed, emptyList(), emptySet()).map { it.packageName })
    }

    @Test
    fun pinnedAppsComeFirstInTheirOwnOrder() {
        val apps = arrangeLauncherApps(installed, listOf("yt", "clock", "removed.app"), emptySet())
        assertEquals(listOf("yt", "clock", "chrome"), apps.map { it.packageName })
        assertTrue(apps[0].pinned)
        assertFalse(apps[2].pinned)
    }

    @Test
    fun hiddenWinsOverPinned() {
        val yt = arrangeLauncherApps(installed, listOf("yt"), setOf("yt")).single { it.packageName == "yt" }
        assertTrue(yt.hidden)
        assertFalse(yt.pinned)
    }

    @Test
    fun savedListIsReadSafely() {
        assertEquals(emptyList(), decodePackageList(null))
        assertEquals(listOf("a", "b"), decodePackageList("a\n\n b \na"))
    }
}
