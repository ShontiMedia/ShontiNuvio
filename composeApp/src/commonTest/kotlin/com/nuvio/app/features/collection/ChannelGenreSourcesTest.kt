package com.nuvio.app.features.collection

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelGenreSourcesTest {
    private val reshet = CollectionSource(addonId = "org.shonti.ilvod", type = "series", catalogId = "ilvod_reshet", title = "רשת 13")
    private val other = CollectionSource(addonId = "data", type = "series", catalogId = "recent")
    private val addons = listOf(addon(listOf("ריאליטי", "דרמה")))

    @Test
    fun aChannelsFolderGetsARowPerGenre() {
        val genres = listOf(reshet, other).channelGenreSources(addons)
        assertEquals(listOf<String?>("ריאליטי", "דרמה"), genres.map { it.genre })
        assertEquals(setOf<String?>("ilvod_reshet"), genres.map { it.catalogId }.toSet())
    }

    @Test
    fun nothingIsAddedWithoutTheAddonOrItsGenres() {
        assertEquals(emptyList(), listOf(reshet).channelGenreSources(emptyList()))
        assertEquals(emptyList(), listOf(reshet).channelGenreSources(listOf(addon(emptyList()))))
        assertEquals(emptyList(), listOf(other).channelGenreSources(addons))
    }

    @Test
    fun aFolderWithTwoChannelsOrItsOwnGenreStaysAsItIs() {
        assertEquals(emptyList(), listOf(reshet, reshet.copy(catalogId = "ilvod_kan")).channelGenreSources(addons))
        assertEquals(emptyList(), listOf(reshet.copy(genre = "דרמה")).channelGenreSources(addons))
    }

    private fun addon(genres: List<String>) = ManagedAddon(
        manifestUrl = "https://ilvod.example/manifest.json",
        manifest = AddonManifest(
            id = "org.shonti.ilvod", name = "ilvod", description = "", version = "1", resources = emptyList(),
            types = listOf("series"), transportUrl = "https://ilvod.example/manifest.json",
            catalogs = listOf(
                AddonCatalog(
                    type = "series", id = "ilvod_reshet", name = "רשת 13",
                    extra = listOf(AddonExtraProperty(name = "genre", options = genres)),
                ),
            ),
        ),
    )
}
