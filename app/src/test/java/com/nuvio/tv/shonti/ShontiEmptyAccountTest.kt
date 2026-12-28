package com.nuvio.tv.shonti

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiEmptyAccountTest {
    private val ours = listOf("https://shonti-nuvio.dev/data")
    private val catalog = "https://catalog.nuvio.tv"

    @Test
    fun `an account with only the add-ons Nuvio starts with is empty`() {
        assertTrue(ShontiBuildService.nothingElse(emptyList(), ours))
        assertTrue(ShontiBuildService.nothingElse(listOf(catalog), emptyList()))
        assertTrue(ShontiBuildService.nothingElse(listOf(catalog, "https://v3-cinemeta.strem.io") + ours, ours))
    }

    @Test
    fun `one add-on of the viewer's own makes the account theirs`() {
        assertFalse(ShontiBuildService.nothingElse(listOf(catalog, "https://mine.example"), ours))
        assertFalse(ShontiBuildService.nothingElse(listOf("https://catalog.nuvio.tv.example"), ours))
    }
}
