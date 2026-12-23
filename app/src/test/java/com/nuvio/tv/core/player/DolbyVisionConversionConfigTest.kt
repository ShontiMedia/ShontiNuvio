package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DolbyVisionConversionConfigTest {

    @Test
    fun `auto keeps mode 1 without fallback`() {
        val config = DolbyVisionConversionConfig(active = true)
        assertEquals(1, config.conversionMode(7))
        assertFalse(config.allowMode2Fallback)
    }
}
