package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals

class AccountAddonPushTest {
    private val build = listOf("https://shonti.example/data/manifest.json")
    private val account = listOf("https://a.example/manifest.json", "https://b.example/manifest.json")

    private fun merged(account: List<String>, local: List<String>) = accountAddonsFirst(account, local, build) { it }

    @Test
    fun `a phone that never read the account adds only what the user added on it`() {
        val added = "https://new.example/manifest.json"
        assertEquals(account + added, merged(account, build + "https://A.example/manifest.json" + added + added))
    }

    @Test
    fun `an empty account takes the local list as it is`() {
        assertEquals(build + "https://new.example/manifest.json", merged(emptyList(), build + "https://new.example/manifest.json"))
    }

    @Test
    fun `the read marks belong to one account`() {
        val saved = AccountListsRead("user-1", setOf(1, 3)).saved()
        assertEquals(setOf(1, 3), AccountListsRead.restore(saved, "user-1").profileIds)
        assertEquals(emptySet(), AccountListsRead.restore(saved, "user-2").profileIds)
        assertEquals(emptySet(), AccountListsRead.restore(null, "user-1").profileIds)
    }
}
