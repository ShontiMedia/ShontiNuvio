package com.nuvio.tv.domain.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface AddonRepository {
    val installedAddonsLoaded: StateFlow<Boolean>
        get() = MutableStateFlow(true)
    fun getInstalledAddons(): Flow<List<Addon>>
    suspend fun fetchAddon(baseUrl: String): NetworkResult<Addon>

    /**
     * [fetchAddon] for a link the user has not approved yet. Null when the address is on the home network:
     * nothing was asked there, and the user has to say yes first.
     */
    suspend fun fetchLinkedAddon(baseUrl: String): NetworkResult<Addon>? = null
    suspend fun addAddon(url: String)
    suspend fun removeAddon(url: String)
    suspend fun setAddonOrder(urls: List<String>)
    suspend fun setAddonEnabled(url: String, enabled: Boolean)
}
