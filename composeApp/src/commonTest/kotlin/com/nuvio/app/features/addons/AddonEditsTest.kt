package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AddonEditsTest {
    private fun account(vararg urls: String) = urls.map { AddonPushItem(it, name = "Name of $it") }

    private fun List<AddonPushItem>.urls() = map { it.url }

    @Test
    fun aChangeHereKeepsWhatAnotherDeviceChanged() {
        // "new" was added and "old" was removed on the TV since this phone read the list.
        val merged = account("a", "b", "new").withEdits(listOf(AddonEdit.Install("mine", "Mine"), AddonEdit.Remove("b")))
        assertEquals(listOf("a", "new", "mine"), merged.urls())
        assertEquals(listOf("Name of a", "Name of new", "Mine"), merged.map { it.name })
        assertEquals(listOf(0, 1, 2), merged.map { it.sortOrder })
    }

    @Test
    fun changesToAnAddonThatIsGoneAreLeftOut() {
        val edits = listOf(
            AddonEdit.SetEnabled("gone", false), AddonEdit.Remove("gone"),
            AddonEdit.Move("gone", "a", after = true), AddonEdit.Move("a", "gone", after = true), AddonEdit.Install("a", "A"),
        )
        assertEquals(account("a", "b").urls(), account("a", "b").withEdits(edits).urls())
    }

    @Test
    fun moveGoesBesideTheSameAddonBothWaysAndCanBeRepeated() {
        val down = AddonEdit.Move("a", "c", after = true)
        assertEquals(listOf("b", "c", "a", "d"), account("a", "b", "c", "d").withEdits(listOf(down, down)).urls())
        val up = AddonEdit.Move("d", "b", after = false)
        assertEquals(listOf("a", "d", "b", "c"), account("a", "b", "c", "d").withEdits(listOf(up)).urls())
    }

    @Test
    fun turnedOffStaysOff() {
        val merged = account("a", "b").withEdits(listOf(AddonEdit.SetEnabled("b", false)))
        assertEquals(listOf(true, false), merged.map { it.enabled })
    }

    @Test
    fun unsentChangesAreKeptPerProfileAndAccount() {
        var saved: String? = null
        fun pending() = PendingAddonEdits(load = { saved }, save = { saved = it })
        pending().add(1, "me", AddonEdit.Remove("a"))
        pending().add(2, "me", AddonEdit.Install("b", "B"))
        pending().add(1, "me", AddonEdit.Move("c", "d", after = true))

        assertEquals(listOf(AddonEdit.Remove("a"), AddonEdit.Move("c", "d", after = true)), pending().of(1, "me"))
        assertTrue(pending().of(1, "someone else").isEmpty())

        pending().sent(1, "me", 1)
        assertEquals(listOf<AddonEdit>(AddonEdit.Move("c", "d", after = true)), pending().of(1, "me"))
        pending().sent(1, "me", 1)
        pending().sent(2, "me", 1)
        assertEquals(null, saved)
    }
}
