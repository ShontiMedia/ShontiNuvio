package com.nuvio.tv.core.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAddonPushTest {
    private val stock = listOf(AccountAddon("https://v3-cinemeta.strem.io"), AccountAddon("https://opensubtitles-v3.strem.io"))
    private val build = listOf("https://shonti.example/data")
    private val account = listOf(
        AccountAddon("https://a.example/manifest.json", name = "Mine", enabled = false),
        AccountAddon("https://b.example")
    )

    @Test
    fun `a device that never read the account keeps its add-ons and adds only what is new`() = runTest {
        val added = AccountAddon("https://new.example")
        val local = stock + AccountAddon("https://A.example/") + AccountAddon("https://shonti.example/data/manifest.json") + added + added
        val plan = AccountAddonPush.plan(local, accountListRead = false, builtIn = build) { account }
        assertEquals(account + added, plan.addons)
        assertFalse(plan.matchesLocal)
    }

    @Test
    fun `nothing is sent when the account can't be read`() = runTest {
        val result = runCatching {
            AccountAddonPush.plan(stock, accountListRead = false, builtIn = build) { throw IllegalStateException("offline") }
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun `an empty account takes the local list as it is`() = runTest {
        val plan = AccountAddonPush.plan(stock, accountListRead = false, builtIn = build) { emptyList() }
        assertEquals(AccountAddonPlan(stock, matchesLocal = true), plan)
    }

    @Test
    fun `after the list was read a removal goes through without reading again`() = runTest {
        val local = account.drop(1)
        val plan = AccountAddonPush.plan(local, accountListRead = true, builtIn = build) { error("not read again") }
        assertEquals(AccountAddonPlan(local, matchesLocal = true), plan)
    }
}
