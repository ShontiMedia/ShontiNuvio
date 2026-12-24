package com.nuvio.app.features.livetv

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class LiveTvXtreamHostsTest {
    private val main = "http://a.example:8080"
    private val backup = "http://b.example/panel"
    private val login = LiveTvXtreamSettings(main, "me", "p@ss", backupServers = listOf(backup))
    private val stream = "/live/me/p%40ss/7.ts"

    /** What each server does; a server that is not here can't be reached. */
    private val answers = mutableMapOf<String, String>()
    private val asked = mutableListOf<String>()
    private val savedLogin = LiveTvXtreamHosts.savedLogin
    private val fetch = LiveTvXtreamHosts.fetch

    @BeforeTest
    fun setUp() {
        LiveTvXtreamHosts.reset()
        LiveTvXtreamHosts.savedLogin = { login }
        LiveTvXtreamHosts.fetch = { url, _ ->
            asked += url
            val answer = answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: error("Failed to connect to host:443")
            if (answer.startsWith("HTTP")) error("Request failed with $answer")
            answer
        }
    }

    @AfterTest
    fun tearDown() {
        LiveTvXtreamHosts.reset()
        LiveTvXtreamHosts.savedLogin = savedLogin
        LiveTvXtreamHosts.fetch = fetch
    }

    @Test
    fun typedAddressesAreSplitAndCompleted() {
        assertEquals(
            listOf("http://b.example:8080", "https://c.example/panel"),
            LiveTvXtreamHosts.parse(" b.example:8080/, https://c.example/panel/player_api.php\nhttp://a.example, B.example:8080", "http://a.example"),
        )
        assertEquals(emptyList(), LiveTvXtreamHosts.parse(" , "))
        assertEquals(5, LiveTvXtreamHosts.parse((1..9).joinToString(",") { "s$it.example" }).size)
    }

    @Test
    fun aServerThatIsDownIsLeftAndComesBack() = runBlocking {
        answers[backup] = "{}"
        assertEquals(backup + stream, LiveTvXtreamHosts.workingLink(main + stream))
        assertEquals(backup + stream, LiveTvXtreamHosts.currentLink(main + stream))
        val before = asked.size
        assertEquals(backup + stream, LiveTvXtreamHosts.workingLink(main + stream))
        assertEquals(before, asked.size)

        answers.clear()
        answers[main] = "{}"
        assertEquals(main + stream, LiveTvXtreamHosts.workingLink(backup + stream, recheck = true))
    }

    @Test
    fun whenNoServerAnswersTheLinkStays() = runBlocking {
        assertEquals(main + stream, LiveTvXtreamHosts.workingLink(main + stream, recheck = true))
    }

    @Test
    fun aRequestGoesToTheBackupButARefusalDoesNot() {
        runBlocking {
            val api = "/player_api.php?username=me&password=p%40ss&action=get_live_streams"
            answers[main] = "HTTP 502"
            answers[backup] = "list"
            assertEquals("list", LiveTvXtreamHosts.getText(main + api, emptyMap()))
            assertEquals(backup + api, asked.last())

            LiveTvXtreamHosts.reset()
            asked.clear()
            answers[main] = "HTTP 403"
            assertFailsWith<IllegalStateException> { LiveTvXtreamHosts.getText(main + api, emptyMap()) }
            assertTrue(asked.none { it.startsWith(backup) })
        }
    }

    @Test
    fun otherLinksAndLoginsAreLeftAlone() {
        assertTrue(LiveTvXtreamHosts.hasBackups("$main/xmltv.php?username=me&password=p%40ss"))
        assertFalse(LiveTvXtreamHosts.hasBackups("$main/live/other/p%40ss/7.ts"))
        assertFalse(LiveTvXtreamHosts.hasBackups("$main/logo.png"))
        assertFalse(LiveTvXtreamHosts.hasBackups("http://a.example:80801$stream"))
        LiveTvXtreamHosts.savedLogin = { login.copy(backupServers = emptyList()) }
        assertFalse(LiveTvXtreamHosts.hasBackups(main + stream))
    }
}
