package com.nuvio.tv.ui.screens.collection

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.shonti.ShontiBuildService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FolderAddonResolverTest {

    private val installed = MutableStateFlow<List<Addon>>(emptyList())
    private val addons = mockk<AddonRepository> {
        every { getInstalledAddons() } returns installed
        every { installedAddonsLoaded } returns MutableStateFlow(true)
    }
    private val build = mockk<ShontiBuildService> {
        every { addonUrlsForFolders(any()) } returns emptyList()
        every { addonUrlsForFolders("built-in") } returns listOf(DATA_URL, OTHER_URL)
    }
    private val resolver = FolderAddonResolver(addons, build)
    private val source = AddonCatalogCollectionSource(addonId = "data", type = "movie", catalogId = "top10")

    @Test
    fun `an installed add-on is used at once`() = runTest {
        installed.value = listOf(addon("data", DATA_URL, "top10"))

        assertEquals(installed.value, resolver.resolve("built-in", listOf(source)))
        assertEquals(0L, currentTime)
        coVerify(exactly = 0) { addons.fetchAddon(any()) }
    }

    @Test
    fun `a built-in folder reads its own add-on when it is not installed`() = runTest {
        val mine = addon("mine", "https://mine.example", "popular")
        val data = addon("data", DATA_URL, "top10")
        installed.value = listOf(mine)
        coEvery { addons.fetchAddon(DATA_URL) } returns NetworkResult.Success(data)

        assertEquals(listOf(mine, data), resolver.resolve("built-in", listOf(source)))
        assertEquals(listOf(mine, data), resolver.resolve("built-in", listOf(source)))
        assertEquals(0L, currentTime)
        coVerify(exactly = 1) { addons.fetchAddon(DATA_URL) }
        coVerify(exactly = 0) { addons.fetchAddon(OTHER_URL) }
        coVerify(exactly = 0) { addons.addAddon(any()) }
    }

    @Test
    fun `an installed add-on with the same id but without the catalog does not hide the built-in one`() = runTest {
        val own = addon("data", "https://mine.example", "popular")
        val data = addon("data", DATA_URL, "top10")
        installed.value = listOf(own)
        coEvery { addons.fetchAddon(DATA_URL) } returns NetworkResult.Success(data)

        assertEquals(listOf(own, data), resolver.resolve("built-in", listOf(source)))
    }

    @Test
    fun `a folder of the viewer's own never gets the built-in add-on`() = runTest {
        installed.value = listOf(addon("mine", "https://mine.example", "popular"))

        assertEquals(installed.value, resolver.resolve("own", listOf(source)))
        coVerify(exactly = 0) { addons.fetchAddon(any()) }
        assertTrue("waited $currentTime ms", currentTime <= 1_500L)
    }

    @Test
    fun `a slow manifest is waited for`() = runTest {
        val data = addon("data", DATA_URL, "top10")
        installed.value = listOf(addon(DATA_URL, DATA_URL))
        coEvery { addons.fetchAddon(DATA_URL) } coAnswers {
            delay(5_000)
            launch { delay(200); installed.value = listOf(data) }
            NetworkResult.Success(data)
        }

        assertEquals(listOf(data), resolver.resolve("own", listOf(source)))
        assertEquals(5_200L, currentTime)
    }

    private fun addon(id: String, url: String, vararg catalogs: String) = Addon(
        id = id,
        name = id,
        version = "1",
        description = null,
        logo = null,
        baseUrl = url,
        catalogs = catalogs.map { CatalogDescriptor(type = ContentType.MOVIE, id = it, name = it) },
        types = listOf(ContentType.MOVIE),
        resources = emptyList()
    )

    private companion object {
        const val DATA_URL = "https://data.example"
        const val OTHER_URL = "https://other.example"
    }
}
