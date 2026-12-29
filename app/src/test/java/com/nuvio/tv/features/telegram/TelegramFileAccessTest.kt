package com.nuvio.tv.features.telegram

import com.nuvio.tv.features.telegram.live.TelegramLiveAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramFileAccessTest {

    @Test
    fun `the app's own links are accepted`() {
        val key = TelegramLiveAccess.newKey()
        val parts = TelegramFileAccess(key).path(12).split('/')
        assertEquals(listOf("", key, "file", "12"), parts)
        assertTrue(TelegramFileAccess(key).allows(parts[1]))
    }

    @Test
    fun `requests without the right key are refused`() {
        for (given in listOf(null, "", "file", "other")) {
            assertFalse(TelegramFileAccess("secret").allows(given))
        }
        assertFalse(TelegramFileAccess("").allows(""))
    }

    @Test
    fun `every start gets another key`() {
        assertNotEquals(TelegramLiveAccess.newKey(), TelegramLiveAccess.newKey())
    }

    @Test
    fun `the route matches the links`() {
        assertEquals("/{key}/file/{fileId}", TelegramFileAccess.ROUTE)
    }
}
