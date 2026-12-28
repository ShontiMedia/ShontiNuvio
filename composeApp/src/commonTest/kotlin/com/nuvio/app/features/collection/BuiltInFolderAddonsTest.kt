package com.nuvio.app.features.collection

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BuiltInFolderAddonsTest {
    private val source = CollectionCatalogSource(addonId = "data", type = "series", catalogId = "country.tr")
    private val data = addon("data", "https://data.example/manifest.json", "country.tr")
    private val other = addon("other", "https://other.example/manifest.json", "country.tr")
    private val mine = addon("mine", "https://mine.example/manifest.json", "popular")
    private val urls = listOf(other.manifestUrl, data.manifestUrl)
    private val asked = mutableListOf<String>()
    private var online = true
    private val finder = BuiltInFolderAddons { url ->
        asked += url
        if (!online) error("offline")
        listOf(data, other).first { it.manifestUrl == url }
    }

    @Test
    fun aFolderWithoutItsAddonIsReadFromTheBuildsOwn() = runTest {
        assertEquals(listOf(data), finder.find(listOf(source), listOf(mine), urls))
        assertEquals(listOf(data), finder.find(listOf(source), listOf(mine), urls))
        assertEquals(urls, asked)
    }

    @Test
    fun nothingIsReadWhenAnInstalledAddonServesTheFolder() = runTest {
        assertEquals(emptyList(), finder.find(listOf(source), listOf(data), urls))
        assertEquals(emptyList(), asked)
    }

    @Test
    fun anInstalledAddonThatIsOffOrStillLoadingIsNotReplaced() = runTest {
        val only = listOf(data.manifestUrl)
        assertEquals(emptyList(), finder.find(listOf(source), listOf(data.copy(enabled = false)), only))
        assertEquals(emptyList(), finder.find(listOf(source), listOf(data.copy(manifest = null)), only))
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aFailedReadIsTriedAgainNextTime() = runTest {
        online = false
        assertEquals(emptyList(), finder.find(listOf(source), emptyList(), listOf(data.manifestUrl)))
        online = true
        assertEquals(listOf(data), finder.find(listOf(source), emptyList(), listOf(data.manifestUrl)))
    }

    private fun addon(id: String, url: String, catalogId: String) = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = id, name = id, description = "", version = "1", resources = emptyList(), types = listOf("series"),
            catalogs = listOf(AddonCatalog(type = "series", id = catalogId, name = catalogId)), transportUrl = url,
        ),
    )
}
