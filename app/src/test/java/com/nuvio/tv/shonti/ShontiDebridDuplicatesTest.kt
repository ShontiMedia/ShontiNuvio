package com.nuvio.tv.shonti

import org.junit.Assert.assertEquals
import org.junit.Test

class ShontiDebridDuplicatesTest {
    private val a = "11111111-1111-4111-8111-111111111111"
    private val b = "22222222-2222-4222-8222-222222222222"
    private val c = "33333333-3333-4333-8333-333333333333"
    private fun gateway(id: String) = "https://shonti-nuvio.dev/aiostreams/stremio/$id/token"
    private fun upstream(id: String) = "https://aiostreams.example.org/stremio/$id/token"
    private val data = "https://shonti-nuvio.dev/shonti-data/stremio/$c/manifest"

    private fun extras(linked: String?, vararg addons: Pair<String, String?>) =
        ShontiDebridDuplicates.extras(addons.map { it.first }, linked) { url -> addons.first { it.first == url }.second }

    @Test
    fun `the other Shonti Debrid goes and the linked one stays`() {
        val list = arrayOf(data to "Shonti Data", gateway(a) to "Shonti Debrid", gateway(b) to "Shonti Debrid")
        assertEquals(setOf(gateway(b)), extras(upstream(a), *list))
        assertEquals(setOf(gateway(a)), extras(upstream(b), *list))
    }

    @Test
    fun `an old install on the upstream address counts too`() {
        assertEquals(setOf(upstream(b)), extras(upstream(a), gateway(a) to "Shonti Debrid", upstream(b) to "Shonti Debrid"))
    }

    @Test
    fun `mobile, 1080p Max and unknown names stay`() {
        for (name in listOf("Shonti Mobile", "Shonti Debrid Mobile", "Shonti Debrid (1080p Max)", "Shonti Free", null)) {
            assertEquals(emptySet<String>(), extras(upstream(a), gateway(a) to "Shonti Debrid", gateway(b) to name))
        }
    }

    @Test
    fun `nothing goes without a linked debrid that is in the list`() {
        val list = arrayOf(gateway(b) to "Shonti Debrid", gateway(c) to "Shonti Debrid")
        assertEquals(emptySet<String>(), extras(null, *list))
        assertEquals(emptySet<String>(), extras(upstream(a), *list))
    }

    @Test
    fun `nothing goes when the linked one is switched off`() {
        val urls = listOf(gateway(a), gateway(b))
        assertEquals(emptySet<String>(), ShontiDebridDuplicates.extras(urls, upstream(a), { it != gateway(a) }) { "Shonti Debrid" })
    }

    @Test
    fun `the same instance on two addresses is not a duplicate`() {
        assertEquals(emptySet<String>(), extras(upstream(a), gateway(a) to "Shonti Debrid", upstream(a) to "Shonti Debrid"))
    }
}
