package com.nuvio.tv.core.deeplink

import com.nuvio.tv.domain.model.Addon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** An addon that a stremio:// or nuvio:// link asked to install, waiting for the user to say yes. */
data class PendingDeepLinkAddon(
    val manifestUrl: String,
    /** Null for an address on the home network: it is not contacted before the user says yes. */
    val addon: Addon?
)

/**
 * Any website or app can open a stremio:// / nuvio:// link, so a link never installs an addon by itself:
 * the user sees the addon's name and host first and confirms.
 */
@Singleton
class DeepLinkAddonConfirmController @Inject constructor() {
    private val _pending = MutableStateFlow<PendingDeepLinkAddon?>(null)
    val pending: StateFlow<PendingDeepLinkAddon?> = _pending.asStateFlow()

    fun request(manifestUrl: String, addon: Addon?) {
        _pending.value = PendingDeepLinkAddon(manifestUrl, addon)
    }

    /** Takes the pending request (if any) so it runs once. */
    fun take(): PendingDeepLinkAddon? = _pending.value.also { _pending.value = null }

    fun dismiss() {
        _pending.value = null
    }
}
