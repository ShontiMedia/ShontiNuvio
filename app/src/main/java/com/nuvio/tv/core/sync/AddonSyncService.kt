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
import kotlinx.coroutines.flow.first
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
    /** Profile and account of the last list that was read, until it is applied here ([remoteListApplied]). */
    @Volatile
    private var lastRead: Pair<Int, String>? = null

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
    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val activeProfile = profileManager.activeProfile
            val profileId = profileManager.activeProfileId.value
            Log.d(TAG, "pushToRemote: activeProfile=${activeProfile?.id} isPrimary=${activeProfile?.isPrimary} usesPrimaryAddons=${activeProfile?.usesPrimaryAddons} profileId=$profileId")

            if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) {
                Log.d(TAG, "Profile ${activeProfile.id} uses primary addons, skipping push")
                return@withContext Result.success(Unit)
            }

            val localUrls = addonPreferences.installedAddonUrls.first()
            val userSetNames = addonPreferences.userSetNames.first()
            val enabledStates = addonPreferences.addonEnabledStates.first()
            Log.d(TAG, "pushToRemote: localUrls count=${localUrls.size} for profile $profileId")

            val ownerId = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to resolve sync owner for addon sync")
                )
            val plan = AccountAddonPush.plan(
                local = localUrls.map { url ->
                    val canonicalUrl = canonicalAddonUrl(url)
                    AccountAddon(
                        url = url,
                        name = userSetNames[canonicalUrl] ?: userSetNames[url],
                        enabled = enabledStates[canonicalUrl] ?: true
                    )
                },
                accountListRead = addonPreferences.accountListReadBy(profileId) == ownerId,
                builtIn = ShontiBuildService.appliedAddonUrls(context),
                readAccount = {
                    fetchRemoteAddons(ownerId, profileId).map { AccountAddon(it.url, it.name, it.enabled) }
                }
            )
            if (!plan.matchesLocal) {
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

            if (plan.matchesLocal) addonPreferences.setAccountListReadBy(profileId, ownerId)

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
            val remoteAddons = fetchRemoteAddons(effectiveUserId, profileId)

            val nameMap = mutableMapOf<String, String>()
            val enabledMap = mutableMapOf<String, Boolean>()
            remoteAddons.forEach { addon ->
                val canonicalUrl = canonicalAddonUrl(addon.url)
                if (!addon.name.isNullOrBlank()) {
                    nameMap[canonicalUrl] = addon.name
                }
                enabledMap[canonicalUrl] = addon.enabled
            }
            if (remoteAddons.isNotEmpty()) {
                addonPreferences.setUserSetNames(nameMap)
                addonPreferences.setAddonEnabledStates(enabledMap)
            }

            lastRead = profileId to effectiveUserId
            Result.success(
                remoteAddons.map { it.url }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get remote addon URLs", e)
            Result.failure(e)
        }
    }

    /**
     * The list from the last [getRemoteAddonUrls] is now this device's list, so from here on a push may replace the
     * account's. Kept with the profile's add-ons, so a sign-out clears it together with them.
     */
    suspend fun remoteListApplied() {
        val (profileId, ownerId) = lastRead ?: return
        // The profile was switched in between: the list went to another profile than the one it was read for.
        if (profileId != remoteProfileId()) return
        addonPreferences.setAccountListReadBy(profileId, ownerId)
    }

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
