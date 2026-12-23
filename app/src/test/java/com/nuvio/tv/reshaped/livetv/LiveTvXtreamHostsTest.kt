package com.nuvio.tv.reshaped.livetv

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LiveTvXtreamHostsTest {

    private val main = MockWebServer()
    private val backup = MockWebServer()
    private val client = OkHttpClient.Builder().addInterceptor(LiveTvXtreamHosts.interceptor).build()
    private lateinit var mainUrl: String
    private lateinit var backupUrl: String
    private var savedBefore = LiveTvXtreamHosts.saved

    @Before
    fun setUp() {
        main.start()
        backup.start()
        mainUrl = main.url("/").toString().trimEnd('/')
        backupUrl = backup.url("/panel").toString()
        LiveTvXtreamHosts.reset()
        LiveTvXtreamHosts.saved = { listOf(login()) }
    }

    @After
    fun tearDown() {
        LiveTvXtreamHosts.saved = savedBefore
        LiveTvXtreamHosts.reset()
        runCatching { main.shutdown() }
        runCatching { backup.shutdown() }
    }

    private fun login() = LiveTvXtreamSettings(mainUrl, "me", "p@ss", listOf(backupUrl))

    private fun api(server: String = mainUrl) = "$server/player_api.php?username=me&password=p%40ss"

    private fun get(url: String): Pair<Int, String> =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body!!.string() }

    @Test
    fun `typed addresses are split, completed and never the main one`() {
        assertEquals(
            listOf("http://b.example:8080", "https://c.example/panel"),
            LiveTvXtreamHosts.parse(" b.example:8080/, https://c.example/panel/player_api.php\nhttp://a.example, B.example:8080", "http://a.example"),
        )
        assertEquals(emptyList<String>(), LiveTvXtreamHosts.parse(" , "))
        assertEquals(5, LiveTvXtreamHosts.parse((1..9).joinToString(",") { "s$it.example" }).size)
    }

    @Test
    fun `a failing main server hands over to the backup, which is then asked first`() {
        main.enqueue(MockResponse().setResponseCode(502))
        backup.enqueue(MockResponse().setBody("one"))
        backup.enqueue(MockResponse().setBody("two"))
        assertEquals(200 to "one", get(api()))
        assertEquals(200 to "two", get(api()))
        assertEquals(1, main.requestCount)
        assertEquals("/panel/player_api.php?username=me&password=p%40ss", backup.takeRequest().path)
    }

    @Test
    fun `an unreachable main server hands over to the backup`() {
        main.shutdown()
        backup.enqueue(MockResponse().setBody("one"))
        assertEquals(200 to "one", get(api()))
    }

    @Test
    fun `a refused login is not tried elsewhere`() {
        main.enqueue(MockResponse().setResponseCode(403))
        assertEquals(403, get(api()).first)
        assertEquals(0, backup.requestCount)
    }

    @Test
    fun `the last server's own error is what is reported`() {
        main.enqueue(MockResponse().setResponseCode(500))
        backup.enqueue(MockResponse().setResponseCode(503))
        assertEquals(503, get(api()).first)
    }

    @Test
    fun `other links never go to the backup`() {
        main.enqueue(MockResponse().setResponseCode(500))
        main.enqueue(MockResponse().setResponseCode(500))
        assertEquals(500, get("$mainUrl/player_api.php?username=other&password=p%40ss").first)
        assertEquals(500, get("$mainUrl/logo.png").first)
        assertEquals(0, backup.requestCount)
        assertFalse(LiveTvXtreamHosts.hasBackups("$mainUrl/live/other/p%40ss/7.ts"))
    }

    @Test
    fun `a login without backup servers is left alone`() {
        LiveTvXtreamHosts.saved = { listOf(login().copy(backupServers = emptyList())) }
        main.enqueue(MockResponse().setResponseCode(500))
        assertEquals(500, get(api()).first)
        assertFalse(LiveTvXtreamHosts.hasBackups("$mainUrl/live/me/p%40ss/7.ts"))
    }

    @Test
    fun `a stream link moves to the server that answers, and back`() = runBlocking {
        val link = "$mainUrl/live/me/p%40ss/7.ts?token=a%2Fb"
        val moved = "$backupUrl/live/me/p%40ss/7.ts?token=a%2Fb"
        assertTrue(LiveTvXtreamHosts.hasBackups(link))
        main.enqueue(MockResponse().setResponseCode(500))
        backup.enqueue(MockResponse().setBody("{}"))
        assertEquals(moved, LiveTvXtreamHosts.workingLink(link))
        // Known to be up: not asked again for the next channel.
        assertEquals(moved, LiveTvXtreamHosts.workingLink(link))
        assertEquals(1, backup.requestCount)
        // The backup fails while playing: the main server is up again.
        backup.enqueue(MockResponse().setResponseCode(500))
        main.enqueue(MockResponse().setBody("{}"))
        assertTrue(LiveTvXtreamHosts.hasBackups(moved))
        assertEquals(link, LiveTvXtreamHosts.workingLink(moved, recheck = true))
    }

    @Test
    fun `backup servers are not part of what a source is`() {
        val source = LiveTvSource("a", LiveTvSourceType.Xtream, mainUrl, xtream = login())
        assertEquals(source.identity, source.copy(xtream = login().copy(backupServers = emptyList())).identity)
    }
}
