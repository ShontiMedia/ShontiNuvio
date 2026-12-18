package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelegramByteRangeTest {
    @Test
    fun ranges() {
        assertEquals(0L to 999L, telegramByteRange(null, null, 1000))
        assertEquals(100L to 999L, telegramByteRange(100, null, 1000))
        assertEquals(100L to 199L, telegramByteRange(100, 199, 1000))
        // end past the file is clamped
        assertEquals(100L to 999L, telegramByteRange(100, 5_000_000, 1000))
        // suffix range = the last N bytes
        assertEquals(500L to 999L, telegramByteRange(null, 500, 1000))
        assertEquals(0L to 999L, telegramByteRange(null, 5000, 1000))
        // not satisfiable
        assertNull(telegramByteRange(1000, null, 1000))
        assertNull(telegramByteRange(300, 200, 1000))
        assertNull(telegramByteRange(null, 0, 1000))
        assertNull(telegramByteRange(0, null, 0))
    }
}
