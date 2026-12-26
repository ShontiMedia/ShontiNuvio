package com.nuvio.tv.features.ilvod

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IlVodGenresTest {
    private fun source(catalogId: String, addonId: String = IlVodAddon.ADDON_ID, genre: String? = null) =
        AddonCatalogCollectionSource(addonId = addonId, type = "series", catalogId = catalogId, genre = genre)

    @Test
    fun `a channel folder gets a tab per genre, each with a catalog id of its own`() {
        val tabs = IlVodGenres.sourcesFor(listOf(source("ilvod_reshet"), source("mdblist.1", addonId = "other")))
        assertTrue("ilvod_reshet.reality" in tabs.map { it.catalogId })
        assertEquals(tabs.size, tabs.map { it.catalogId }.toSet().size)
        tabs.forEach { assertNotNull(IlVodGenres.genreOf(it)) }
    }

    @Test
    fun `other folders and channels without genres stay as they are`() {
        assertTrue(IlVodGenres.sourcesFor(listOf(source("ilvod_c14"))).isEmpty())
        assertTrue(IlVodGenres.sourcesFor(listOf(source("ilvod_kan", addonId = "other"))).isEmpty())
        assertTrue(IlVodGenres.sourcesFor(listOf(source("ilvod_kan"), source("ilvod_keshet"))).isEmpty())
        assertTrue(IlVodGenres.sourcesFor(emptyList()).isEmpty())
    }

    @Test
    fun `catalog ids name the channel and the genre`() {
        assertEquals("kan" to null, IlVodGenres.parseCatalogId("ilvod_kan"))
        assertEquals("drama", IlVodGenres.parseCatalogId("ilvod_kan.drama")?.second?.id)
        assertNull(IlVodGenres.parseCatalogId("ilvod_kan.nothing"))
        assertNull(IlVodGenres.parseCatalogId("top"))
        assertNull(IlVodGenres.genreOf(source("ilvod_kan")))
    }
}
