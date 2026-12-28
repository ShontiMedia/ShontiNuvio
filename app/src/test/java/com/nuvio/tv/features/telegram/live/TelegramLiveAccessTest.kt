package com.nuvio.tv.features.telegram.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramLiveAccessTest {
    private val access = TelegramLiveAccess("secret")

    private fun String.value() = substringAfter('=')

    @Test
    fun `requests without the right key are refused`() {
        for (given in listOf(null, "", "other")) {
            assertFalse(access.allowsList(given))
            assertFalse(access.allowsChannel(given))
            assertFalse(access.allowsPhoto(1L, given))
        }
        assertFalse(TelegramLiveAccess("").allowsChannel(""))
    }

    @Test
    fun `the app's own links and headers are accepted`() {
        assertTrue(access.allowsList(access.listQuery.value()))
        assertTrue(access.allowsChannel(access.headers[TelegramLiveAccess.HEADER]))
        assertTrue(access.allowsPhoto(-100L, access.photoQuery(-100L).value()))
    }

    @Test
    fun `a photo link opens only that photo`() {
        val photo = access.photoQuery(1L).value()
        assertFalse(access.allowsPhoto(2L, photo))
        assertFalse(access.allowsChannel(photo))
        assertFalse(access.allowsList(photo))
    }

    @Test
    fun `other links get no key`() {
        assertEquals(emptyMap<String, String>(), TelegramLiveServer.headersFor("http://example.com/tglive/1/index.m3u8"))
        assertEquals(emptyMap<String, String>(), TelegramLiveServer.headersFor("http://127.0.0.1:1/tglive/1/index.m3u8"))
        assertNotEquals(TelegramLiveAccess.newKey(), TelegramLiveAccess.newKey())
    }
}
