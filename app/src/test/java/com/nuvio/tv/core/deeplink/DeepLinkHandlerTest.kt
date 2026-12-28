package com.nuvio.tv.core.deeplink

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.repository.TrackingAddonConsentController
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkHandlerTest {
    private val repository = mockk<AddonRepository>(relaxed = true)
    private val confirm = DeepLinkAddonConfirmController()
    private val handler = DeepLinkHandler(repository, mockk<TrackingAddonConsentController>(relaxed = true), confirm, mockk(relaxed = true))
    private val url = "http://192.168.1.5/manifest.json"

    @Test
    fun `a home network link asks first and is not contacted before the yes`() = runTest {
        coEvery { repository.fetchLinkedAddon(url) } returns null

        assertEquals(DeepLinkInstallResult.ConsentRequired, handler.installAddon(url))

        assertEquals(url, confirm.pending.value?.manifestUrl)
        assertNull(confirm.pending.value?.addon)
        coVerify(exactly = 0) { repository.fetchAddon(any()) }
        coVerify(exactly = 0) { repository.addAddon(any()) }
    }

    @Test
    fun `after the yes a home network addon that does not answer is not installed`() = runTest {
        coEvery { repository.fetchAddon(url) } returns NetworkResult.Error("no answer")

        val result = handler.installConfirmed(PendingDeepLinkAddon(url, addon = null))

        assertEquals("no answer", result.message)
        coVerify(exactly = 0) { repository.addAddon(any()) }
    }
}
