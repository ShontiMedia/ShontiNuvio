package com.nuvio.app.features.streams

import android.app.Application
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Playing a film before its search ended, then going back to the source list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StreamsRepositoryResumeTest {
    private val server = MockWebServer()
    private val slowMayAnswer = CountDownLatch(1)

    @Before
    fun prepare() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        PlayerSettingsStorage.initialize(context)
        AddonStorage.initialize(context)
        PlayerSettingsRepository.clearLocalState()
        PlayerSettingsRepository.ensureLoaded()
        AddonRepository.clearLocalState()
        StreamSearchSessions.clear()
        StreamsRepository.clear()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.path.orEmpty().removePrefix("/").substringBefore('/')
                if (request.path.orEmpty().endsWith("manifest.json")) {
                    return MockResponse().setBody(
                        """{"id":"$name","name":"$name","description":"","version":"1","resources":["stream"],"types":["movie"],"catalogs":[]}""",
                    )
                }
                if (name == "slow") slowMayAnswer.await(20, TimeUnit.SECONDS)
                return MockResponse().setBody("""{"streams":[{"name":"$name","url":"https://example.com/$name.mkv"}]}""")
            }
        }
        server.start()
        AddonStorage.saveInstalledAddonUrls(
            ProfileRepository.activeProfileId,
            listOf("fast", "slow").map { server.url("/$it/manifest.json").toString() },
        )
        AddonRepository.initialize()
        withTimeout(10_000) { AddonRepository.awaitManifestsLoaded() }
    }

    @After
    fun tearDown() = runBlocking {
        slowMayAnswer.countDown()
        StreamsRepository.clear()
        StreamSearchSessions.clear()
        AddonRepository.clearLocalState()
        PlayerSettingsRepository.clearLocalState()
        server.shutdown()
    }

    @Test
    fun goingBackAddsTheSourcesThatWereStillSearching() = runBlocking {
        load()
        awaitState { it.names() == listOf("fast") }
        StreamsRepository.cancelLoading()
        assertFalse(StreamsRepository.uiState.value.isAnyLoading)

        load()
        // What was found is still on screen, and nothing plays by itself.
        assertTrue("fast" in StreamsRepository.uiState.value.names())
        slowMayAnswer.countDown()
        val finished = awaitState { !it.isAnyLoading }

        assertEquals(listOf("fast", "slow"), finished.names().sorted())
        assertNull(finished.autoPlayStream)
        assertFalse(finished.isDirectAutoPlayFlow)
        assertEquals(1, streamRequests("slow"), "the search is joined, not started again")
    }

    @Test
    fun aFinishedSearchStaysAsItIs() = runBlocking {
        slowMayAnswer.countDown()
        load()
        val finished = awaitState { it.names().size == 2 && !it.isAnyLoading }
        StreamsRepository.cancelLoading()

        load()
        assertEquals(finished.names(), StreamsRepository.uiState.value.names())
        assertFalse(StreamsRepository.uiState.value.isAnyLoading)
    }

    @Test
    fun aPluginListOnScreenDoesNotShrinkWhileItsResultsComeAgain() {
        val a = stream("a")
        val b = stream("b")
        val c = stream("c")

        assertEquals(listOf(a, b), pluginStreamsToShow(shown = listOf(a, b), found = listOf(a), stillLoading = true))
        assertEquals(listOf(a, b, c), pluginStreamsToShow(shown = listOf(a, b), found = listOf(c, a, b), stillLoading = true))
        assertEquals(listOf(a), pluginStreamsToShow(shown = listOf(a, b), found = listOf(a), stillLoading = false))
    }

    private var requested = mutableListOf<String>()

    private fun streamRequests(name: String): Int {
        while (true) requested += server.takeRequest(0, TimeUnit.SECONDS)?.path ?: break
        return requested.count { it.startsWith("/$name/stream/") }
    }

    private fun load() = StreamsRepository.load(type = "movie", videoId = "tt2026")

    private suspend fun awaitState(condition: (StreamsUiState) -> Boolean): StreamsUiState =
        withTimeout(10_000) { StreamsRepository.uiState.first(condition) }

    private fun StreamsUiState.names(): List<String> = groups.flatMap { it.streams }.mapNotNull { it.name }

    private fun stream(name: String) =
        StreamItem(name = name, url = "https://example.com/$name.mkv", addonName = "Plugin", addonId = "plugin")
}
