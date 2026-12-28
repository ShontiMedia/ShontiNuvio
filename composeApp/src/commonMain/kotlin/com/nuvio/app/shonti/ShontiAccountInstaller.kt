package com.nuvio.app.shonti

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.addons.httpPostJson
import com.nuvio.app.features.debrid.DebridProviders
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthState
import com.nuvio.app.features.trakt.TraktAuthStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * "Install Shonti to your account" (owner 2026-12-19): one tap reads what this phone already holds (the debrid key in
 * Integrations, the Shonti debrid link, the Gemini token, Trakt) and puts the matching Shonti build on the signed-in
 * Nuvio account.
 *
 * Also keeps a backup of those connections inside the account's profile settings blob, so a new phone or a
 * reinstall gets Trakt, debrid and Gemini back. A restore only fills an empty slot and never replaces a connection
 * this phone has.
 */
object ShontiAccountInstaller {
    private val log = Logger.withTag("ShontiInstall")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false; explicitNulls = false }

    enum class Slot { TRAKT, DEBRID, GEMINI }

    data class Report(
        val signedIn: Boolean,
        /** "linked" = already had the Shonti debrid link, "app" = built from the key in Integrations, null = free. */
        val debridFrom: String?,
        val debridProvider: String?,
        /** bad-key, not-premium, rate-limited, build-failed or network, when the key could not be used. */
        val debridProblem: String?,
        val gemini: Boolean,
        val trakt: Boolean,
        val ok: Boolean,
    )

    suspend fun installToAccount(): Report {
        val auth = AuthRepository.state.value
        val signedIn = auth is AuthState.Authenticated && !auth.isAnonymous
        var debridFrom: String? = if (ShontiBuildService.debridManifestUrl != null) "linked" else null
        var provider: String? = null
        var problem: String? = null
        if (debridFrom == null) {
            DebridSettingsRepository.ensureLoaded()
            val s = DebridSettingsRepository.snapshot()
            val pick = listOf(
                DebridProviders.REAL_DEBRID_ID to s.realDebridApiKey,
                DebridProviders.TORBOX_ID to s.torboxApiKey,
                DebridProviders.PREMIUMIZE_ID to s.premiumizeApiKey,
            ).firstOrNull { it.second.isNotBlank() }
            if (pick != null) {
                provider = pick.first
                val result = runCatching { buildDebrid(pick.first, pick.second.trim()) }
                    .onFailure { log.w(it) { "debrid build" } }
                    .getOrNull()
                when {
                    result == null -> problem = "network"
                    result.ok && !result.manifestUrl.isNullOrBlank() -> {
                        ShontiBuildService.restoreConnections(result.manifestUrl, null)
                        debridFrom = "app"
                    }
                    else -> problem = result.reason ?: "build-failed"
                }
            }
        }
        val ok = ShontiBuildService.reapply()
        TraktAuthRepository.ensureLoaded()
        return Report(
            signedIn = signedIn,
            debridFrom = debridFrom,
            debridProvider = provider,
            debridProblem = problem,
            gemini = ShontiBuildService.subsToken != null,
            trakt = TraktAuthRepository.isAuthenticated.value,
            ok = ok,
        )
    }

    private suspend fun buildDebrid(provider: String, key: String): DebridReply {
        val body = buildJsonObject {
            put("provider", provider)
            put("key", key)
            put("lang", ShontiBuildService.metaLanguage)
            ShontiBuildService.subsToken?.let { put("subs", it) }
        }.toString()
        return json.decodeFromString(DebridReply.serializer(), httpPostJson(DEBRID_URL, body))
    }

    // ---- connections backup in the account (profile settings blob) ----

    /**
     * What goes into the account. A slot this phone has wins; an empty slot keeps the account's last backup (a fresh
     * phone must not wipe it before the restore), unless the viewer disconnected it here.
     */
    fun exportBackup(profileId: Int = ProfileRepository.activeProfileId): String {
        val cached = readCache(profileId)
        // Connected here again: a disconnect mark from earlier no longer applies.
        if (ShontiBuildService.debridManifestUrl != null) unforget(profileId, Slot.DEBRID)
        if (ShontiBuildService.subsToken != null) unforget(profileId, Slot.GEMINI)
        val trakt = localTrakt(profileId) ?: cached.trakt.takeUnless { forgotten(profileId, Slot.TRAKT) }
        val debrid = ShontiBuildService.debridManifestUrl ?: cached.debrid.takeUnless { forgotten(profileId, Slot.DEBRID) }
        val gemini = ShontiBuildService.subsToken ?: cached.gemini.takeUnless { forgotten(profileId, Slot.GEMINI) || geminiGone(it) }
        if (trakt == null && debrid == null && gemini == null) return ""
        return json.encodeToString(Backup.serializer(), Backup(trakt = trakt, debrid = debrid, gemini = gemini))
    }

    /** The account's backup arrived (settings pull): remember it and fill what this phone is missing. */
    fun restoreFromAccount(payload: String, profileId: Int = ProfileRepository.activeProfileId) {
        val backup = parse(payload) ?: return
        ShontiStorage.putString(cacheKey(profileId), payload)
        if (localTrakt(profileId) == null && backup.trakt?.isAuthenticated == true && !forgotten(profileId, Slot.TRAKT)) {
            runCatching {
                TraktAuthStorage.savePayload(profileId, json.encodeToString(TraktAuthState.serializer(), backup.trakt))
                if (profileId == ProfileRepository.activeProfileId) TraktAuthRepository.onProfileChanged(profileId)
                log.i { "Trakt restored from the account backup" }
            }.onFailure { log.w(it) { "Trakt restore" } }
        }
        ShontiBuildService.restoreConnections(
            backup.debrid.takeUnless { forgotten(profileId, Slot.DEBRID) },
            backup.gemini.takeUnless { forgotten(profileId, Slot.GEMINI) || geminiGone(it) },
        )
    }

    private fun geminiGone(token: String?): Boolean = token != null && ShontiBuildService.isGeminiGone(token)

    /**
     * The viewer disconnected a slot on this phone: the backup drops it too (a later connect clears the mark). Trakt is
     * per profile; the debrid link and the Gemini token are one per phone, so they are marked for every profile.
     */
    fun forget(slot: Slot, profileId: Int = ProfileRepository.activeProfileId) {
        val others = if (slot == Slot.TRAKT) emptyList() else ProfileRepository.state.value.profiles.map { it.profileIndex }
        (others + profileId).distinct().forEach { ShontiStorage.putString(forgetKey(it, slot), "1") }
    }

    private fun unforget(profileId: Int, slot: Slot) {
        if (forgotten(profileId, slot)) ShontiStorage.putString(forgetKey(profileId, slot), null)
    }

    private fun forgotten(profileId: Int, slot: Slot): Boolean = ShontiStorage.getString(forgetKey(profileId, slot)) == "1"

    private fun localTrakt(profileId: Int): TraktAuthState? {
        val payload = runCatching { TraktAuthStorage.loadPayload(profileId) }.getOrNull()?.trim().orEmpty()
        if (payload.isEmpty()) return null
        val state = runCatching { json.decodeFromString(TraktAuthState.serializer(), payload) }.getOrNull() ?: return null
        if (!state.isAuthenticated) return null
        // Signed in here again: a sign-out mark from earlier no longer applies.
        unforget(profileId, Slot.TRAKT)
        return state.copy(pendingAuthorizationState = null, pendingAuthorizationStartedAtMillis = null, pendingCodeVerifier = null)
    }

    private fun readCache(profileId: Int): Backup = parse(ShontiStorage.getString(cacheKey(profileId))) ?: Backup()

    private fun parse(payload: String?): Backup? {
        if (payload.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(Backup.serializer(), payload) }.getOrNull()
    }

    private fun cacheKey(profileId: Int) = "connections_backup_p$profileId"
    private fun forgetKey(profileId: Int, slot: Slot) = "connections_forget_${slot.name.lowercase()}_p$profileId"

    @Serializable
    private data class Backup(
        val trakt: TraktAuthState? = null,
        val debrid: String? = null,
        val gemini: String? = null,
    )

    @Serializable
    private data class DebridReply(
        val ok: Boolean = false,
        val manifestUrl: String? = null,
        val provider: String? = null,
        val reason: String? = null,
    )

    private const val DEBRID_URL = "https://shonti-nuvio.dev/api/public/app/debrid"
}
