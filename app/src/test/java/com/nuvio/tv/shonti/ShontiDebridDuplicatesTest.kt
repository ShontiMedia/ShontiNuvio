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
    private val both = listOf(data to "Shonti Data", gateway(a) to "Shonti Debrid", gateway(b) to "Shonti Debrid")
    private val none = emptySet<String>()

    private fun plan(
        linked: String?,
        addons: List<Pair<String, String?>> = both,
        handled: Set<String> = none,
        disabled: Set<String> = none,
    ) = ShontiDebridDuplicates.plan(addons.map { it.first }, linked, handled, { it !in disabled }) { url ->
        addons.first { it.first == url }.second
    }

    @Test
    fun `the other Shonti Debrid goes off and the linked one stays on`() {
        assertEquals(ShontiDebridDuplicates.Plan(setOf(gateway(b)), none, setOf(gateway(b))), plan(upstream(a)))
        assertEquals(ShontiDebridDuplicates.Plan(setOf(gateway(a)), none, setOf(gateway(a))), plan(upstream(b)))
    }

    @Test
    fun `an old install on the upstream address counts too`() {
        val list = listOf(gateway(a) to "Shonti Debrid", upstream(b) to "Shonti Debrid")
        assertEquals(setOf(upstream(b)), plan(upstream(a), list).off)
    }

    @Test
    fun `mobile, 1080p Max and unknown names stay`() {
        for (name in listOf("Shonti Mobile", "Shonti Debrid Mobile", "Shonti Debrid (1080p Max)", "Shonti Free", null)) {
            assertEquals(none, plan(upstream(a), listOf(gateway(a) to "Shonti Debrid", gateway(b) to name)).off)
        }
    }

    @Test
    fun `nothing goes off without a linked debrid that is in the list and on`() {
        assertEquals(none, plan(null).off)
        assertEquals(none, plan(upstream(c), both.drop(1)).off)
        assertEquals(none, plan(upstream(a), disabled = setOf(gateway(a))).off)
    }

    @Test
    fun `one the viewer switched on again stays on`() {
        val first = plan(upstream(a))
        assertEquals(none, plan(upstream(a), handled = first.handled).off)
        // Seen while off (another device did it), then switched on again: stays on here too.
        val seenOff = plan(upstream(a), disabled = setOf(gateway(b)))
        assertEquals(none, seenOff.off)
        assertEquals(none, plan(upstream(a), handled = seenOff.handled).off)
    }

    @Test
    fun `linking the one that is off swaps the two`() {
        val swapped = plan(upstream(b), handled = setOf(gateway(b)), disabled = setOf(gateway(b)))
        assertEquals(setOf(gateway(b)), swapped.on)
        assertEquals(setOf(gateway(a)), swapped.off)
        assertEquals(setOf(gateway(a)), swapped.handled)
    }

    @Test
    fun `a site install that replaced the linked one starts anew`() {
        val replaced = plan(upstream(a), listOf(gateway(b) to "Shonti Debrid"), handled = setOf(gateway(b)))
        assertEquals(ShontiDebridDuplicates.Plan(none, none, none), replaced)
    }

    @Test
    fun `the same instance on two addresses is not a duplicate`() {
        val list = listOf(gateway(a) to "Shonti Debrid", upstream(a) to "Shonti Debrid")
        assertEquals(none, plan(upstream(a), list).off)
    }
}
