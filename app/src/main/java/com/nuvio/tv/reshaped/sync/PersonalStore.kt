package com.nuvio.tv.reshaped.sync

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.LibraryPreferences
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.LibraryStatusChange
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.shonti.ShontiBuildService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Reads and writes [PersonalData] where the app itself keeps it. */
internal object PersonalStore {
    private const val AUTH_WAIT_MS = 10_000L

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface PersonalEntryPoint {
        fun authManager(): AuthManager
        fun profileManager(): ProfileManager
        fun library(): LibraryPreferences
        fun progress(): WatchProgressPreferences
        fun watched(): WatchedItemsPreferences
        fun addons(): AddonPreferences
        fun addonRepository(): AddonRepository
        fun trackingSettings(): TraktSettingsDataStore
        fun build(): ShontiBuildService
    }

    private fun stores(context: Context) =
        EntryPointAccessors.fromApplication(context.applicationContext, PersonalEntryPoint::class.java)

    /** Calls [onAccount] every time a Nuvio account turns out to be signed in. Never returns. */
    suspend fun watchAccount(context: Context, onAccount: () -> Unit) {
        stores(context).authManager().authState.collect { if (it is AuthState.FullAccount) onAccount() }
    }

    /** True only when it is certain that no Nuvio account is signed in. */
    suspend fun withoutAccount(context: Context): Boolean =
        withTimeoutOrNull(AUTH_WAIT_MS) {
            stores(context).authManager().authState.first { it !is AuthState.Loading }
        } is AuthState.SignedOut

    suspend fun read(context: Context, profileId: Int): PersonalData {
        val stores = stores(context)
        // With Trakt, Simkl or MDBList as the source, the lists here are emptied and theirs count.
        val trackedHere = stores.trackingSettings().getWatchProgressSource(profileId) == WatchProgressSource.NUVIO_SYNC
        return PersonalData(
            library = stores.library().getAllItems(profileId).filterNot { ServerItemRef.isServerId(it.id) }
                .associateBy(PersonalSections::libraryKey),
            progress = if (!trackedHere) null else
                stores.progress().getAllRawEntries(profileId).filterValues { !ServerItemRef.isServerId(it.contentId) },
            watched = if (!trackedHere) null else
                stores.watched().getAllItems(profileId).filterNot { ServerItemRef.isServerId(it.contentId) }
                    .associateBy(PersonalSections::watchedKey),
            addons = readAddons(stores, profileId),
        )
    }

    /** The viewer's own add-ons; ours come from the site on every device, and may hold this one's keys. */
    private suspend fun readAddons(stores: PersonalEntryPoint, profileId: Int): Map<String, PersonalAddon>? {
        val profile = stores.profileManager().activeProfile
        if (stores.profileManager().activeProfileId.value != profileId) return null
        if (profile != null && !profile.isPrimary && profile.usesPrimaryAddons) return null
        val states = stores.addons().addonEnabledStates.first()
        val names = stores.addons().userSetNames.first()
        return stores.addons().installedAddonUrls.first()
            .filterNot { stores.build().managesAddon(it) }
            .associateWith { PersonalAddon(enabled = states[it] ?: true, name = names[it]) }
    }

    suspend fun apply(context: Context, profileId: Int, changes: PersonalChanges) {
        val stores = stores(context)
        changes.libraryRemoved.forEach { stores.library().removeItem(it.id, it.type, profileId) }
        changes.libraryAdded.forEach { stores.library().addItem(it, profileId) }
        stores.library().applyStatusChanges(
            changes.libraryStatusChanged.mapNotNull { item ->
                item.status?.let { LibraryStatusChange(item.id, item.type, it, item.statusUpdatedAt) }
            },
            profileId,
        )
        if (changes.progressChanged.isNotEmpty() || changes.progressRemoved.isNotEmpty()) {
            // 0 = only a later watch replaces one saved here, also one saved while this round ran.
            stores.progress().applyRemoteChanges(
                upserts = changes.progressChanged, deletes = changes.progressRemoved,
                lastSuccessfulPushMs = 0L, profileId = profileId,
            )
        }
        if (changes.watchedAdded.isNotEmpty() || changes.watchedRemoved.isNotEmpty()) {
            stores.watched().applyRemoteChanges(
                upserts = changes.watchedAdded,
                deletes = changes.watchedRemoved.map { Triple(it.contentId, it.season, it.episode) },
                profileId = profileId,
            )
        }
        applyAddons(stores, profileId, changes)
    }

    private suspend fun applyAddons(stores: PersonalEntryPoint, profileId: Int, changes: PersonalChanges) {
        // Add-ons are written to the profile in front, so not when that changed meanwhile.
        fun stillHere() = stores.profileManager().activeProfileId.value == profileId
        changes.addonsRemoved.forEach { if (stillHere()) stores.addonRepository().removeAddon(it) }
        if (changes.addonsChanged.isEmpty()) return
        changes.addonsChanged.forEach { (url, addon) ->
            if (!stillHere()) return
            stores.addonRepository().addAddon(url)
            stores.addonRepository().setAddonEnabled(url, addon.enabled)
        }
        val named = changes.addonsChanged.mapNotNull { (url, addon) -> addon.name?.let { url to it } }
        if (named.isNotEmpty() && stillHere()) {
            stores.addons().setUserSetNames(stores.addons().userSetNames.first() + named)
        }
    }
}
