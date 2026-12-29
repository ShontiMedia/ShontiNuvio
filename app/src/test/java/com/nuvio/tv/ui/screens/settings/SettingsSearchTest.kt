package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private val anyEntry = settingsSearchIndex.first()

    private fun item(title: String, path: String = "", description: String = "", other: String = "") =
        SettingsSearchItem(anyEntry, title, path, description, other)

    private fun titles(items: List<SettingsSearchItem>, typed: String) = searchSettings(items, typed).map { it.title }

    @Test
    fun `quotes, vowel points and case do not matter`() {
        assertEquals("דברים", searchKey("דְּבָרִים"))
        assertEquals("ארהב", searchKey("ארה״ב"))
        assertEquals("hdr10 dolby vision", searchKey(" HDR10 / Dolby-Vision "))
    }

    @Test
    fun `the closest titles come first`() {
        val items = listOf(
            item("העברת כתוביות לנגן חיצוני"),
            item("גודל", path = "הפעלה • כתוביות"),
            item("מראה", description = "צבע וגודל של כתוביות"),
            item("כתוביות בטריילר"),
            item("כתוביות")
        )
        assertEquals(
            listOf("כתוביות", "כתוביות בטריילר", "העברת כתוביות לנגן חיצוני", "גודל", "מראה"),
            titles(items, "כתוביות")
        )
    }

    @Test
    fun `every word has to be found, in any order`() {
        val items = listOf(item("גודל", path = "הפעלה • כתוביות"), item("גודל מטמון"))
        assertEquals(listOf("גודל"), titles(items, "כתוביות גודל"))
    }

    @Test
    fun `english names find hebrew settings`() {
        assertEquals(listOf("מצב לילה"), titles(listOf(item("מצב לילה", other = "Night mode")), "night"))
    }

    @Test
    fun `one letter or only signs find nothing`() {
        val items = listOf(item("אבג"))
        assertTrue(searchSettings(items, "א").isEmpty())
        assertTrue(searchSettings(items, " -- ").isEmpty())
    }

    @Test
    fun `no setting is listed twice in one place`() {
        val places = settingsSearchIndex.map { listOf(it.title, it.category, it.integration, it.section, it.mode) }
        assertEquals(places.size, places.distinct().size)
    }

    @Test
    fun `each mode finds only the rows its pages have`() {
        val categories = SettingsCategory.entries
        val essential = visibleSettingsSearchEntries(categories, isEssentialMode = true).map { it.title }
        val advanced = visibleSettingsSearchEntries(categories, isEssentialMode = false).map { it.title }
        assertTrue(R.string.essential_subtitle_language in essential)
        assertFalse(R.string.playback_net_http2 in essential)
        assertTrue(R.string.playback_net_http2 in advanced)
        assertFalse(R.string.essential_subtitle_language in advanced)
    }

    @Test
    fun `a page the profile cannot see is not searched`() {
        val found = visibleSettingsSearchEntries(listOf(SettingsCategory.LAYOUT), isEssentialMode = false)
        assertTrue(found.isNotEmpty())
        assertTrue(found.all { it.category == SettingsCategory.LAYOUT })
    }

    @Test
    fun `a title that is in two groups is taken only in the right one`() {
        val target = SettingsSearchTarget()
        target.open(SettingsSearchHit(row = "Second language", section = "Subtitles"))
        assertFalse(target.wants("Second language", "Audio"))
        assertFalse(target.wants("Language", "Subtitles"))
        assertTrue(target.wants("Second language", "Subtitles"))
        assertTrue(target.wants("Second language", null))
        assertTrue(target.wants("Second language: Hebrew", null))
    }

    @Test
    fun `a hidden row leads to its group and then ends`() {
        val target = SettingsSearchTarget()
        target.open(SettingsSearchHit(row = "Row", section = "Group"))
        target.notFound()
        assertEquals(SettingsSearchHit(row = "Group", section = null), target.pending)
        assertEquals(0, target.misses)
        target.notFound()
        assertNull(target.pending)
        assertEquals(1, target.misses)
    }

    @Test
    fun `reaching the row ends the search quietly`() {
        val target = SettingsSearchTarget()
        target.open(SettingsSearchHit(row = "Row", section = null))
        target.reached()
        target.cancel()
        assertNull(target.pending)
        assertEquals(0, target.misses)
    }
}
