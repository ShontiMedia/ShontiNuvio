package com.nuvio.app.features.addons

import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A stremio:// / nuvio:// link must never install an add-on before the user says yes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkAddonInstallTest {
    private val server = MockWebServer()
    private val manifestUrl get() = server.url("/addon/manifest.json").toString()

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SettingsInitializer().create(context)
        AddonStorage.initialize(context)
        AddonRepository.clearLocalState()
        server.start()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"id":"test.link","name":"Link add-on","version":"1.0.0","description":"","resources":["stream"],"types":["movie"],"catalogs":[]}""",
            ),
        )
    }

    @After
    fun tearDown() {
        AddonRepository.dismissLinkInstall()
        AddonRepository.clearLocalState()
        server.shutdown()
    }

    @Test
    fun linkInstallsOnlyAfterConfirmation(): Unit = runBlocking {
        val before = AddonRepository.uiState.value.addons.size

        val result = assertIs<AddAddonResult.LinkConfirmationRequired>(
            AddonRepository.addAddon(manifestUrl, fromLink = true),
        )
        AddonRepository.requestLinkInstall(result.manifest)
        assertEquals(before, AddonRepository.uiState.value.addons.size)

        assertIs<AddAddonResult.Success>(AddonRepository.installFromLink(result.manifest))
        assertNull(AddonRepository.pendingLinkInstall.value)
        assertTrue(AddonRepository.uiState.value.addons.any { it.manifestUrl == manifestUrl })
    }
}
