package com.nuvio.app.features.collection

import com.nuvio.app.features.addons.AddonManifestParser
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.fetchAddonResponseText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shonti (like the TV's FolderAddonResolver): the built-in folders can stay on Home while the add-ons they were made
 * for are not installed, for example after signing in to an account that has add-ons but no folders of its own. Such a
 * folder is read straight from the build's add-on, without installing it or changing anything in the account.
 */
internal class BuiltInFolderAddons(
    private val load: suspend (String) -> ManagedAddon = { url ->
        ManagedAddon(manifestUrl = url, manifest = AddonManifestParser.parse(url, fetchAddonResponseText(url)))
    },
) {
    private val loaded = mutableMapOf<String, ManagedAddon>()

    /**
     * The add-ons among [builtInUrls] that serve the [sources] nothing in [installed] serves. One that is installed is
     * left out: it is still loading, or the viewer switched it off.
     */
    suspend fun find(
        sources: List<CollectionCatalogSource>,
        installed: List<ManagedAddon>,
        builtInUrls: List<String>,
    ): List<ManagedAddon> {
        val missing = sources.filter { installed.findCollectionCatalog(it) == null }
        val installedUrls = installed.map { it.manifestUrl }.toSet()
        val found = mutableListOf<ManagedAddon>()
        withTimeoutOrNull(MAX_WAIT_MS) {
            for (url in builtInUrls.filter { it !in installedUrls }) {
                if (missing.all { found.findCollectionCatalog(it) != null }) break
                val addon = loaded[url] ?: fetch(url) ?: continue
                if (missing.any { it.addonId == addon.manifest?.id && listOf(addon).findCollectionCatalog(it) != null }) {
                    found += addon
                }
            }
        }
        return found
    }

    private suspend fun fetch(url: String): ManagedAddon? = try {
        load(url).also { loaded[url] = it }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        null
    }

    private companion object {
        const val MAX_WAIT_MS = 8_000L
    }
}
