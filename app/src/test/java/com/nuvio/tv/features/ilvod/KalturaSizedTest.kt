package com.nuvio.tv.features.ilvod

import org.junit.Assert.assertEquals
import org.junit.Test

class KalturaSizedTest {
    private val url = "https://images.frp1.ott.kaltura.com/Service.svc/GetImage/p/5031/entry_id/x/version/4"

    @Test
    fun `an address without a size asks for one`() {
        assertEquals("$url/width/400/height/600/quality/75", kalturaSized(url, 400, 600))
    }

    @Test
    fun `an address with a size, or from another host, stays as it is`() {
        assertEquals("$url/width/90/height/90", kalturaSized("$url/width/90/height/90", 400, 600))
        assertEquals("https://img.mako.co.il/a.jpg", kalturaSized("https://img.mako.co.il/a.jpg", 400, 600))
    }
}
