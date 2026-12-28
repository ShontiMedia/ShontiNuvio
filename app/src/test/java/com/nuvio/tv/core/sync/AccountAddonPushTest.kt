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

    private fun list(vararg names: String) = names.map { AccountAddon("https://$it.example") }
    private fun List<AccountAddon>.names() = map { it.url.removePrefix("https://").substringBefore('.') }

    @Test
    fun `a change here keeps what another device changed since`() = runTest {
        val base = list("a", "b", "c")
        // The phone added d and removed c; here b went and e came.
        val plan = AccountAddonPush.plan(list("a", "c", "e"), accountListRead = true, builtIn = build, base = base) {
            list("a", "b", "d")
        }
        assertEquals(listOf("a", "d", "e"), plan.addons.names())
        assertFalse(plan.matchesLocal)
    }

    @Test
    fun `moving and turning off reach the account, and its new add-on keeps its neighbour`() {
        val base = list("a", "b", "c")
        val local = listOf(base[2].copy(enabled = false), base[0], base[1])
        val remote = listOf(base[0].copy(name = "Renamed", url = "https://A.example/manifest.json"), list("new")[0], base[1], base[2])
        val merged = AccountAddonPush.merge(base, local, remote)
        assertEquals(listOf("c", "A", "new", "b"), merged.names())
        assertEquals(listOf(false, true, true, true), merged.map { it.enabled })
        assertEquals("Renamed", merged[1].name)
    }

    @Test
    fun `nothing changed here means the account's list as it is`() {
        val base = list("a", "b")
        val remote = listOf(list("z")[0], list("b")[0].copy(enabled = false))
        assertEquals(remote, AccountAddonPush.merge(base, base, remote))
    }

    @Test
    fun `an add-on put first here goes first in the account`() {
        assertEquals(listOf("new", "a", "b"), AccountAddonPush.merge(list("a", "b"), list("new", "a", "b"), list("a", "b")).names())
    }
}
