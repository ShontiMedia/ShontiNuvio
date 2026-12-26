package com.nuvio.tv.ui.screens.collection

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.findCollectionCatalog
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.shonti.ShontiBuildService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The add-ons that serve a folder's rows.
 *
 * Normally these are the enabled add-ons. The built-in folders can also stay on Home while the add-ons they were
 * made for are not installed (signing in to an account that has add-ons but no folders of its own). Those folders
 * are then read straight from the built-in add-on, without installing it or changing anything in the account.
 */
@Singleton
class FolderAddonResolver @Inject constructor(
    private val addonRepository: AddonRepository,
    private val buildService: ShontiBuildService
) {
    private val builtIn = ConcurrentHashMap<String, Addon>()

    suspend fun resolve(collectionId: String, sources: List<AddonCatalogCollectionSource>): List<Addon> {
        val now = addonRepository.getInstalledAddons().first().enabledAddons()
        // Another add-on may have a catalog with the same id, so the folder's own add-on is looked for too.
        val missing = sources.filterNot { source -> now.any { it.id == source.addonId } && now.serves(source) }
        if (missing.isEmpty()) return now

        val extra = builtInAddonsFor(collectionId, missing)
        val ids = sources.map { it.addonId }.toSet()
        if ((now + extra).hasAll(ids)) return now + extra
        return awaitInstalled(ids) + extra
    }

    private suspend fun builtInAddonsFor(
        collectionId: String,
        missing: List<AddonCatalogCollectionSource>
    ): List<Addon> {
        val found = mutableListOf<Addon>()
        withTimeoutOrNull(MAX_WAIT_MS) {
            for (url in buildService.addonUrlsForFolders(collectionId)) {
                if (missing.all { found.serves(it) }) break
                val addon = builtIn[url]
                    ?: (addonRepository.fetchAddon(url) as? NetworkResult.Success)?.data?.also { builtIn[url] = it }
                    ?: continue
                if (missing.any { listOf(addon).serves(it) }) found += addon
            }
        }
        return found
    }

    /**
     * Opened right after start-up or after an add-on change, the list can still be empty or hold a placeholder
     * (address only, no manifest yet) for an add-on whose manifest is slow. Placeholders are fetched once, and the
     * wait ends as soon as nothing that could still bring the add-ons is left, at the latest after [MAX_WAIT_MS].
     */
    private suspend fun awaitInstalled(ids: Set<String>): List<Addon> {
        val enabled = addonRepository.getInstalledAddons().map { it.enabledAddons() }
        withTimeoutOrNull(MAX_WAIT_MS) {
            coroutineScope {
                val ready = async { enabled.first { it.hasAll(ids) } }
                val fetches = async {
                    addonRepository.installedAddonsLoaded.first { it }
                    enabled.first().filter { it.catalogs.isEmpty() && it.id == it.baseUrl }
                        .map { async { addonRepository.fetchAddon(it.baseUrl) } }
                        .awaitAll()
                    // The list updates a moment after a fetch, or when the account's add-ons arrive.
                    withTimeoutOrNull(SETTLE_MS) { ready.await() }
                    ready.cancel()
                }
                ready.join()
                fetches.cancel()
            }
        }
        return enabled.first()
    }

    private fun List<Addon>.hasAll(ids: Set<String>) = ids.all { id -> any { it.id == id } }

    private fun List<Addon>.serves(source: AddonCatalogCollectionSource) = any { addon ->
        addon.catalogs.findCollectionCatalog(source.type, source.catalogId) != null ||
            addon.catalogs.findCollectionCatalog(source.type, source.catalogId.substringBefore(",")) != null
    }

    private companion object {
        const val MAX_WAIT_MS = 8_000L
        const val SETTLE_MS = 1_500L
    }
}
