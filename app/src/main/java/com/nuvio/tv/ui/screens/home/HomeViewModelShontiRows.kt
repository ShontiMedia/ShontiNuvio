package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** ShontiNuvio: long-press on a Home folder: move its whole row up/down, or hide it from Home. */
internal fun HomeViewModel.shontiMoveCollectionRow(collectionId: String, delta: Int) {
    val key = "collection_$collectionId"
    val order = synchronized(catalogStateLock) { catalogOrder.toMutableList() }
    val from = order.indexOf(key)
    if (from < 0) return
    // Step over rows the viewer has hidden, so every press visibly moves the row.
    var to = from
    do {
        to += delta
    } while (to in order.indices && order[to] in disabledHomeCatalogKeys)
    if (to !in order.indices) return
    order.add(to, order.removeAt(from))
    viewModelScope.launch { layoutPreferenceDataStore.setHomeCatalogOrderKeys(order) }
}

internal fun HomeViewModel.shontiHideCollectionRow(collectionId: String) {
    val key = "collection_$collectionId"
    viewModelScope.launch {
        val disabled = layoutPreferenceDataStore.disabledHomeCatalogKeys.first()
        if (key !in disabled) layoutPreferenceDataStore.setDisabledHomeCatalogKeys(disabled + key)
    }
}
