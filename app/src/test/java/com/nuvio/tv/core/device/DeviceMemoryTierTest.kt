package com.nuvio.tv.core.device

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceMemoryTierTest {
    private fun scrapers(ramMb: Long) = DeviceMemoryTier.computePluginScraperConcurrency(
        lowRam = DeviceMemoryTier.computeIsLowRam(ramMb, isLowRamDevice = false),
        constrained = DeviceMemoryTier.computeIsConstrained(ramMb, isLowRamDevice = false)
    )

    @Test
    fun smallBoxesRunFewerScrapersAtOnce() {
        assertEquals(3, scrapers(1_400))
        assertEquals(6, scrapers(1_850))
        assertEquals(10, scrapers(3_800))
    }
}
