package com.nuvio.app.shonti

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NuvioStartingAddonsTest {
    private val ours = listOf("https://shonti-nuvio.dev/data/manifest.json")
    private val catalog = "https://catalog.nuvio.tv/manifest.json"
    private val cinemeta = "https://v3-cinemeta.strem.io/manifest.json"

    @Test
    fun anAccountWithOnlyNuviosAddonsIsEmpty() {
        assertTrue(NuvioStartingAddons.nothingElse(emptyList(), ours))
        assertTrue(NuvioStartingAddons.nothingElse(listOf(catalog), emptyList()))
        assertTrue(NuvioStartingAddons.nothingElse(listOf("https://Catalog.nuvio.tv/", cinemeta) + ours, ours))
    }

    @Test
    fun oneAddonOfTheViewersMakesTheAccountTheirs() {
        assertFalse(NuvioStartingAddons.nothingElse(listOf(catalog, "https://mine.example/manifest.json"), ours))
        assertFalse(NuvioStartingAddons.nothingElse(listOf("https://catalog.nuvio.tv.example/manifest.json"), ours))
        assertFalse(NuvioStartingAddons.nothingElse(listOf("https://catalog.nuvio.tv/mine/manifest.json"), ours))
    }
}
