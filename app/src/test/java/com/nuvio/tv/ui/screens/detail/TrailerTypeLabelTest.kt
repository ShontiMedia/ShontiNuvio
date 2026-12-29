package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailerTypeLabelTest {

    private val texts = mapOf(
        R.string.detail_tab_trailer to "trailer text",
        R.string.trailer_type_teaser to "teaser text",
        R.string.trailer_type_behind_the_scenes to "behind text"
    )

    private fun label(type: String?) = localizedTrailerType(type) { texts.getValue(it) }

    @Test
    fun `known kinds use the text of the app language`() {
        assertEquals("trailer text", label("Trailer"))
        assertEquals("teaser text", label(" teaser "))
        assertEquals("behind text", label("Behind the Scenes"))
    }

    @Test
    fun `every kind has its own text`() {
        val kinds = listOf(
            "Trailer", "Teaser", "Clip", "Featurette", "Behind the Scenes", "Bloopers", "Opening Credits"
        )
        assertEquals(kinds.size, kinds.mapNotNull(::trailerTypeStringRes).distinct().size)
    }

    @Test
    fun `an unknown kind stays as the catalog wrote it`() {
        assertEquals("Recap", label("Recap"))
    }

    @Test
    fun `no kind gives no label`() {
        assertNull(label(null))
        assertNull(label("  "))
    }
}
