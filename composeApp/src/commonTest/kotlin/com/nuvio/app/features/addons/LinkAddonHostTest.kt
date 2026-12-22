package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkAddonHostTest {
    @Test
    fun showsOnlyTheRealHost() {
        assertEquals("addon.example.com", linkAddonHost("https://addon.example.com/SECRET-KEY/manifest.json"))
        assertEquals("evil.example", linkAddonHost("https://trusted.com@evil.example/manifest.json"))
    }
}
