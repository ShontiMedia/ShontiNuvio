package com.nuvio.tv.core.deeplink

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.repository.TrackingAddonConsentController
import com.nuvio.tv.data.repository.isTrackingAddon
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class DeepLinkHandler @Inject constructor(
    private val addonRepository: AddonRepository,
    private val trackingAddonConsentController: TrackingAddonConsentController,
    private val confirmController: DeepLinkAddonConfirmController,
    @ApplicationContext private val context: Context
) {
    /**
     * Fetches the addon a link points to and asks the user to confirm; nothing is installed here. An address on
     * the home network is not contacted before the user confirms.
     * Returns [DeepLinkInstallResult.ConsentRequired] when the confirmation dialog is up.
     */
    suspend fun installAddon(manifestUrl: String): DeepLinkInstallResult {
        return when (val result = addonRepository.fetchLinkedAddon(manifestUrl)) {
            null -> {
                confirmController.request(manifestUrl, addon = null)
                DeepLinkInstallResult.ConsentRequired
            }
            is NetworkResult.Success -> {
                confirmController.request(manifestUrl, result.data)
                DeepLinkInstallResult.ConsentRequired
            }
            is NetworkResult.Error -> DeepLinkInstallResult.Error(result.message)
            NetworkResult.Loading -> DeepLinkInstallResult.Error(context.getString(R.string.addon_error_invalid_url))
        }
    }

    /** The user confirmed the link's addon: install it (tracking addons still get their own consent). */
    suspend fun installConfirmed(pending: PendingDeepLinkAddon): DeepLinkInstallResult {
        val addon = pending.addon ?: when (val result = addonRepository.fetchAddon(pending.manifestUrl)) {
            is NetworkResult.Success -> result.data
            is NetworkResult.Error -> return DeepLinkInstallResult.Error(result.message)
            NetworkResult.Loading -> return DeepLinkInstallResult.Error(context.getString(R.string.addon_error_invalid_url))
        }
        if (addon.isTrackingAddon) {
            trackingAddonConsentController.request(pending.manifestUrl, addon)
            return DeepLinkInstallResult.ConsentRequired
        }
        addonRepository.addAddon(pending.manifestUrl)
        val addonName = addon.displayName.ifBlank { addon.baseUrl }
        return DeepLinkInstallResult.Success(context.getString(R.string.addon_install_success, addonName))
    }
}

sealed interface DeepLinkInstallResult {
    val message: String

    data class Success(
        override val message: String
    ) : DeepLinkInstallResult

    data class Error(
        override val message: String
    ) : DeepLinkInstallResult

    data object ConsentRequired : DeepLinkInstallResult {
        override val message: String = ""
    }
}
