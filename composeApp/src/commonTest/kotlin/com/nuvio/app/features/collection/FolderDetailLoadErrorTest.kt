package com.nuvio.app.features.collection

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FolderDetailLoadErrorTest {
    private val failed = FolderTab(label = "Series", isLoading = false, error = "Unable to resolve host")
    private val empty = FolderTab(label = "Movies", isLoading = false)
    private val loaded = empty.copy(items = listOf(MetaPreview(id = "tt1", type = "movie", name = "Film")))

    private fun state(vararg tabs: FolderTab, isLoading: Boolean = false) =
        FolderDetailUiState(tabs = tabs.toList(), isLoading = isLoading)

    @Test
    fun `a folder whose sources failed reports why`() {
        assertEquals("Unable to resolve host", state(failed, failed).loadError)
        assertEquals("Unable to resolve host", state(empty, failed).loadError)
    }

    @Test
    fun `a failure without a message still counts`() {
        assertEquals("", state(failed.copy(error = "")).loadError)
    }

    @Test
    fun `an empty loading or filled folder has no error`() {
        assertNull(state(empty).loadError)
        assertNull(state(failed, isLoading = true).loadError)
        assertNull(state(failed, loaded).loadError)
    }
}
