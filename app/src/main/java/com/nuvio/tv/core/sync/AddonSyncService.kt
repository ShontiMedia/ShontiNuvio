package com.nuvio.tv.core.sync

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.supabase.SupabaseAddon
import com.nuvio.tv.shonti.ShontiBuildService
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "AddonSyncService"

@Singleton
class AddonSyncService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity
) {
    private class ReadList(val profileId: Int, val ownerId: String, val addons: List<AccountAddon>)

    /** The last list that was read, until it is applied here ([remoteListApplied]). */
    @Volatile
    private var lastRead: ReadList? = null
    private val pushMutex = Mutex()

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /**
     * Push local addon URLs to Supabase via RPC.
     * Uses a SECURITY DEFINER function to handle RLS for linked devices.
     */
    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) { pushMutex.withLock { push() } }

    /** The user changed the add-ons here: kept until it is in the account, so a pull before that doesn't undo it. */
    suspend fun markChanged() {
        val profile = profileManager.activeProfile
        if (profile != null && !profile.isPrimary && profile.usesPrimaryAddons) return
        addonPreferences.setUnsentChanges(profileManager.activeProfileId.value, true)
    }

    private suspend fun push(): Result<Unit> {
        return try {
            val activeProfile = profileManager.activeProfile
            val profileId = profileManager.activeProfileId.value
            Log.d(TAG, "pushToRemote: activeProfile=${activeProfile?.id} isPrimary=${activeProfile?.isPrimary} usesPrimaryAddons=${activeProfile?.usesPrimaryAddons} profileId=$profileId")

            if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) {
                Log.d(TAG, "Profile ${activeProfile.id} uses primary addons, skipping push")
                return Result.success(Unit)
            }

            val ownerId = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
                ?: return Result.failure(
                    IllegalStateException("Unable to resolve sync owner for addon sync")
                )
            val known = addonPreferences.knownAddonLists(profileId)
            val accountListRead = known.readBy == ownerId
            Log.d(TAG, "pushToRemote: local count=${known.local.size} for profile $profileId")
            val plan = AccountAddonPush.plan(
                local = known.local,
                accountListRead = accountListRead,
                builtIn = ShontiBuildService.appliedAddonUrls(context),
                base = known.base,
                readAccount = { fetchRemoteAddons(ownerId, profileId).map(::toAccountAddon) }
            )
            if (!plan.matchesLocal && !accountListRead) {
                Log.w(TAG, "pushToRemote: account list not read on this device yet, keeping its add-ons")
            }

            val params = buildJsonObject {
                put("p_addons", buildJsonArray {
                    plan.addons.forEachIndexed { index, addon ->
                        addJsonObject {
                            put("url", addon.url)
                            put("sort_order", index)
                            put("enabled", addon.enabled)
                            if (!addon.name.isNullOrBlank()) {
                                put("name", addon.name)
                            }
                        }
                    }
                })
                put("p_profile_id", profileId)
                putSyncOriginClientId(syncClientIdentity)
            }
            Log.d(TAG, "pushToRemote: calling RPC sync_push_addons with profile_id=$profileId")
            withJwtRefreshRetry {
                postgrest.rpc("sync_push_addons", params)
            }

            val now = addonPreferences.knownAddonLists(profileId)
            if (plan.matchesLocal || accountListRead) {
                // What other devices changed comes here too, under anything the user changed while this was sent.
                val here = AccountAddonPush.merge(base = known.local, local = now.local, remote = plan.addons)
                if (!AccountAddonPush.sameList(here, now.local)) addonPreferences.applyAccountList(profileId, here)
                addonPreferences.setAccountList(profileId, ownerId, plan.addons)
            }
            if (AccountAddonPush.sameList(now.local, known.local)) addonPreferences.setUnsentChanges(profileId, false)

            Log.d(TAG, "Pushed ${plan.addons.size} addons to remote for profile $profileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push addons to remote", e)
            Result.failure(e)
        }
    }

    suspend fun getRemoteAddonUrls(): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val effectiveUserId = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to resolve sync owner for addon sync")
                )

            val profileId = remoteProfileId()
            val account = fetchRemoteAddons(effectiveUserId, profileId).map(::toAccountAddon)
            // A change made here that the account doesn't have yet goes on top of its list.
            val known = addonPreferences.knownAddonLists(profileId)
            val addons = if (known.unsent && known.base != null && known.readBy == effectiveUserId && account.isNotEmpty()) {
                AccountAddonPush.merge(known.base, known.local, account)
            } else {
                account
            }

            if (addons.isNotEmpty()) {
                addonPreferences.setUserSetNames(
                    addons.filter { !it.name.isNullOrBlank() }.associate { canonicalAddonUrl(it.url) to it.name.orEmpty() }
                )
                addonPreferences.setAddonEnabledStates(addons.associate { canonicalAddonUrl(it.url) to it.enabled })
            }

            lastRead = ReadList(profileId, effectiveUserId, account)
            Result.success(addons.map { it.url })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get remote addon URLs", e)
            Result.failure(e)
        }
    }

    /**
     * The list from the last [getRemoteAddonUrls] is now this device's list, so from here on a push may change the
     * account's, and a change that waited is sent now. Kept with the profile's add-ons, so a sign-out clears it together with them.
     */
    suspend fun remoteListApplied() {
        val read = lastRead ?: return
        // The profile was switched in between: the list went to another profile than the one it was read for.
        if (read.profileId != remoteProfileId()) return
        addonPreferences.setAccountList(read.profileId, read.ownerId, read.addons)
        if (addonPreferences.knownAddonLists(read.profileId).unsent) pushToRemote()
    }

    private fun toAccountAddon(addon: SupabaseAddon) = AccountAddon(addon.url, addon.name, addon.enabled)

    private fun remoteProfileId(): Int {
        val activeProfile = profileManager.activeProfile
        return if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) 1
        else profileManager.activeProfileId.value
    }

    private suspend fun fetchRemoteAddons(ownerId: String, profileId: Int): List<SupabaseAddon> =
        withJwtRefreshRetry {
            postgrest.from("addons")
                .select { filter {
                    eq("user_id", ownerId)
                    eq("profile_id", profileId)
                } }
                .decodeList<SupabaseAddon>()
        }.sortedBy { it.sortOrder }
}
