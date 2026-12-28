package com.nuvio.tv.shonti

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.domain.model.AuthState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio: the build the app starts with when nobody is signed in to a Nuvio account.
 *
 * The addon list and the collections come from shonti-nuvio.dev (/api/public/app/build), the same ones a
 * free install from the site writes, so they change without an app release. A signed-in Nuvio account always
 * wins: this service does nothing then, and the account sync replaces the local list.
 *
 * One exception (owner, 2026-12-01): a signed-in account that is EMPTY (no add-ons besides Nuvio's stock
 * Cinemeta/OpenSubtitles) gets the build like a guest, and the app's own sync pushes it up to the account. From
 * then on that account counts as built here, so "refresh" keeps updating our add-ons there (and only ours).
 *
 * Only the addons this service wrote itself are ever replaced; anything the viewer added stays.
 */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ShontiBuildEntryPoint {
    fun shontiBuildService(): ShontiBuildService
}

@Singleton
class ShontiBuildService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val collectionsDataStore: CollectionsDataStore,
    private val pluginManager: com.nuvio.tv.core.plugin.PluginManager,
    private val addonRepository: com.nuvio.tv.domain.repository.AddonRepository,
    private val layoutPreferences: com.nuvio.tv.data.local.LayoutPreferenceDataStore,
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager,
    private val okHttpClient: OkHttpClient,
    private val addonSyncService: com.nuvio.tv.core.sync.AddonSyncService,
    private val collectionSyncService: com.nuvio.tv.core.sync.CollectionSyncService,
    private val pluginSyncService: com.nuvio.tv.core.sync.PluginSyncService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val mutex = Mutex()
    private val geminiMutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** What happened the last time the build was applied, for the settings row ("ok:..." or "error:..."). */
    val lastStatus: String?
        get() = prefs.getString(KEY_STATUS, null)

    /**
     * Applies the build whenever the app is signed out (at start, and after a sign-out), retrying a few
     * times when the network is not up yet or the site cannot be reached.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    fun start() {
        scope.launch {
            authManager.authState
                .distinctUntilChangedBy { (it as? AuthState.FullAccount)?.userId ?: it::class.simpleName }
                .collect { state ->
                    when (state) {
                        // Let the sign-out reset (it clears profile data) finish before writing.
                        is AuthState.SignedOut -> delay(SIGN_OUT_SETTLE_MS)
                        // Let the startup pull of the account finish first; an empty account then gets the build.
                        is AuthState.FullAccount -> delay(SIGN_IN_SETTLE_MS)
                        else -> return@collect
                    }
                    for (wait in RETRY_DELAYS_MS) {
                        if (wait > 0) delay(wait)
                        val ok = runCatching { applyIfSignedOut() }
                            .onFailure { setStatus("error:${it.javaClass.simpleName}: ${it.message}") }
                            .getOrDefault(false)
                        if (ok || lastStatus == "account") break
                    }
                    // English mode: the build (catalog names, Shonti Data titles) follows the app language.
                    runCatching { followAppLanguage() }
                    // An account with add-ons of its own: put Shonti's in order there, once (owner 2026-12-08).
                    if (state is AuthState.FullAccount && (lastStatus == "account" || lastStatus?.startsWith("ok:") == true)) {
                        runCatching { tidyAccountOnce() }
                            .onFailure { setStatus("error:${it.javaClass.simpleName}: ${it.message}") }
                    }
                    runCatching { checkExtraDebrid() }.onFailure { Log.w(TAG, "extra debrid check failed", it) }
                }
        }
        // Safety net: if something wipes the add-ons after we applied them (a late sign-out reset, a
        // profile switch), re-apply. Only when ALL of ours are gone, so a user removing one add-on stays removed.
        scope.launch {
            addonPreferences.installedAddonUrls
                .debounce(WIPE_DEBOUNCE_MS)
                .collect { urls ->
                    val ours = readList(scopedKey(KEY_APPLIED))
                    if (ours.isEmpty()) return@collect
                    val current = urls.map(::canonical)
                    val anyLeft = ours.any { url -> current.any { it.equals(url, true) } }
                    if (anyLeft) return@collect
                    // Guest only: in an account, our add-ons vanishing means someone changed the account on purpose.
                    if (authManager.authState.first { it !is AuthState.Loading } !is AuthState.SignedOut) return@collect
                    Log.d(TAG, "built-in add-ons gone, re-applying")
                    runCatching { applyIfSignedOut(force = true) }
                        .onFailure { setStatus("error:${it.javaClass.simpleName}: ${it.message}") }
                }
        }
        // Non-Compose code (the Telegram series library) checks this to stay out of kids profiles.
        scope.launch {
            ShontiContentFilter.init(context)
            profileManager.activeProfileId.collect { id ->
                ShontiKidsState.active = isKidsProfile(id)
                ShontiContentFilter.activeProfileId = id
            }
        }
        // In an account with add-ons of its own, each profile's Shonti add-ons are put in order the first time it opens.
        scope.launch {
            profileManager.activeProfileId
                .drop(1)
                .distinctUntilChanged()
                .collect { id ->
                    if (isKidsProfile(id)) return@collect
                    delay(PROFILE_SWITCH_SETTLE_MS * 4)
                    if (profileManager.activeProfileId.value != id) return@collect
                    if (authManager.authState.first { it !is AuthState.Loading } !is AuthState.FullAccount) return@collect
                    runCatching { tidyAccountOnce() }
                        .onFailure { setStatus("error:${it.javaClass.simpleName}: ${it.message}") }
                    runCatching { checkExtraDebrid() }.onFailure { Log.w(TAG, "extra debrid check failed", it) }
                }
        }
        // Kids profiles carry their own build: switching into one (re)applies it on that profile.
        scope.launch {
            profileManager.activeProfileId
                .drop(1)
                .distinctUntilChanged()
                .collect { id ->
                    val release = id.toString() in kidsReleaseIds()
                    // With "connections for all profiles" on, every profile gets the build again on switch, so the
                    // Gemini key and debrid linked once on this TV reach its add-ons too.
                    if (!isKidsProfile(id) && !release && !shareAllProfiles) return@collect
                    delay(PROFILE_SWITCH_SETTLE_MS)
                    if (profileManager.activeProfileId.value != id) return@collect
                    runCatching { if (release) releaseActiveKids() else applyIfSignedOut() }
                        .onFailure { setStatus("error:${it.javaClass.simpleName}: ${it.message}") }
                }
        }
    }

    // ---- Kids profiles --------------------------------------------------------------------------------------

    fun isKidsProfile(profileId: Int): Boolean = profileId.toString() in kidsProfileIds()

    val activeIsKids: Boolean get() = isKidsProfile(profileManager.activeProfileId.value)

    fun activeProfileIdNow(): Int = profileManager.activeProfileId.value

    /** The active profile id as a flow, so screens can react when a kids profile is opened. */
    val activeProfileIdFlow: kotlinx.coroutines.flow.StateFlow<Int> get() = profileManager.activeProfileId

    private fun kidsProfileIds(): Set<String> = prefs.getStringSet(KEY_KIDS_PROFILES, emptySet()).orEmpty().toSet()

    /** Kids profiles turned back into regular ones from the main profile; cleaned up the next time they open. */
    private fun kidsReleaseIds(): Set<String> = prefs.getStringSet(KEY_KIDS_RELEASE, emptySet()).orEmpty().toSet()

    /** How old a kids profile's content may be. [cap] is the contentrating the kids Data add-on is asked for. */
    enum class KidsAge(val key: String, val cap: String?) {
        UpTo7("7", "G"),
        UpTo12("12", "PG"),
        /** Everything the kids Data add-on offers: its widest cap (it treats a missing cap as PG). */
        All("all", "PG-13"),
    }

    fun kidsAge(profileId: Int): KidsAge {
        val key = prefs.getString("${KEY_KIDS_AGE}$profileId", null)
        return KidsAge.values().firstOrNull { it.key == key } ?: KidsAge.UpTo12
    }

    /**
     * From the main profile: the age level of a kids profile. The kids build is applied again the next time that
     * profile opens, since its Data add-on address (and so the build signature) changes.
     */
    fun setKidsAge(profileId: Int, age: KidsAge) {
        prefs.edit().putString("${KEY_KIDS_AGE}$profileId", age.key).apply()
    }

    /** The kids build caps its Data add-on with contentrating=PG; the profile's age level replaces that cap (and sets it on "tonight (kids)"). */
    private fun withKidsAge(url: String): String {
        if (!activeIsKids) return url
        val cap = kidsAge(profileManager.activeProfileId.value).cap
        if (cap == "PG") return url
        if (KIDS_PG_CAP.containsMatchIn(url)) return url.replace(KIDS_PG_CAP, "$1$cap")
        // "Tonight (kids)" carries no cap in its address and defaults to PG on the server: add ours.
        if (url.contains("/tonight/kids/", ignoreCase = true) && !url.contains("contentrating=", ignoreCase = true)) {
            return url + (if ('?' in url) "&" else "?") + "contentrating=" + cap
        }
        return url
    }

    fun appContext(): Context = context

    /** Every profile on this device, for the main profile's content filter. */
    fun allProfiles(): List<com.nuvio.tv.domain.model.UserProfile> = profileManager.profiles.value

    /** The kids profiles, for the main profile's list (id to name). */
    fun kidsProfiles(): List<com.nuvio.tv.domain.model.UserProfile> =
        profileManager.profiles.value.filter { isKidsProfile(it.id) }

    /** Applied/signature keys: a kids profile keeps its own, so it never overwrites the regular build's record. */
    private fun scopedKey(base: String): String {
        val id = profileManager.activeProfileId.value
        return if (isKidsProfile(id)) "${base}_kids$id" else base
    }

    enum class KidsResult { Ok, PrimaryProfile, SignedIn, Failed }

    /**
     * Marks the active profile as a kids profile: kids Data with a PG cap, kids folders, no plugins. Only for a
     * profile other than the main one. Works signed out and inside a Nuvio account (owner 2026-12-08): in an account
     * with add-ons of its own, only this profile's add-ons and folders are replaced and pushed to the account; the
     * other profiles are never touched. Turning it back is done from the main profile ([releaseKidsProfile]), so a
     * child cannot switch it off from inside the kids profile.
     */
    suspend fun makeActiveProfileKids(): KidsResult = withContext(Dispatchers.IO) {
        val state = authManager.authState.first { it !is AuthState.Loading }
        if (state !is AuthState.SignedOut && state !is AuthState.FullAccount) return@withContext KidsResult.SignedIn
        val profile = profileManager.activeProfile ?: return@withContext KidsResult.Failed
        if (profile.isPrimary) return@withContext KidsResult.PrimaryProfile
        val id = profile.id.toString()
        // The kids profile must hold its own add-ons and plugins, not borrow the main profile's.
        if (profile.usesPrimaryAddons || profile.usesPrimaryPlugins) {
            profileManager.updateProfile(profile.copy(usesPrimaryAddons = false, usesPrimaryPlugins = false))
        }
        prefs.edit()
            .putStringSet(KEY_KIDS_PROFILES, kidsProfileIds() + id)
            .putStringSet(KEY_KIDS_RELEASE, kidsReleaseIds() - id)
            .apply()
        if (runCatching { applyIfSignedOut(force = true) }.getOrDefault(false)) KidsResult.Ok else KidsResult.Failed
    }

    /** From the main profile: the kids profile goes back to a regular one the next time it is opened. */
    fun releaseKidsProfile(profileId: Int) {
        val id = profileId.toString()
        prefs.edit()
            .putStringSet(KEY_KIDS_PROFILES, kidsProfileIds() - id)
            .putStringSet(KEY_KIDS_RELEASE, kidsReleaseIds() + id)
            .apply()
    }

    /** Runs inside a released kids profile: drops the kids add-ons and folders, then applies the regular build. */
    private suspend fun releaseActiveKids() {
        val id = profileManager.activeProfileId.value
        val kidsKey = "${KEY_APPLIED}_kids$id"
        mutex.withLock {
            val kidsApplied = readList(kidsKey)
            val current = addonPreferences.installedAddonUrls.first().map(::canonical)
            addonPreferences.setAddonOrder(current.filter { url -> kidsApplied.none { it.equals(url, true) } })
            // Its folders were the kids ones; the regular build brings the regular folders back.
            collectionsDataStore.setCollections(emptyList())
            prefs.edit()
                .remove(kidsKey)
                .remove("${KEY_SIGNATURE}_kids$id")
                .remove("${KEY_COLLECTION_IDS}_kids$id")
                .putStringSet(KEY_KIDS_RELEASE, kidsReleaseIds() - id.toString())
                .apply()
        }
        if (!isBuiltInBuildActive()) {
            // An account with its own add-ons: the regular build does not apply here, so the released profile goes
            // back to sharing the main profile's add-ons and plugins instead of staying empty.
            profileManager.activeProfile?.takeIf { !it.isPrimary }?.let {
                profileManager.updateProfile(it.copy(usesPrimaryAddons = true, usesPrimaryPlugins = true))
            }
            collectionSyncService.pushToRemote()
            return
        }
        applyIfSignedOut(force = true)
    }

    // ---- Local profile PINs (signed out) ---------------------------------------------------------------------
    // Profile PINs normally live on the Nuvio account. Signed out there is no account, so a parent locking the
    // grown-up profiles keeps the PIN on the device instead (only a salted hash is stored).

    fun hasLocalPin(profileId: Int): Boolean = prefs.contains(localPinKey(profileId))

    fun localPinStates(): Map<Int, Boolean> = prefs.all.keys
        .filter { it.startsWith(KEY_LOCAL_PIN_PREFIX) }
        .mapNotNull { it.removePrefix(KEY_LOCAL_PIN_PREFIX).toIntOrNull() }
        .associateWith { true }

    fun setLocalPin(profileId: Int, pin: String) {
        prefs.edit().putString(localPinKey(profileId), hashPin(profileId, pin)).apply()
    }

    fun verifyLocalPin(profileId: Int, pin: String): Boolean {
        val stored = prefs.getString(localPinKey(profileId), null) ?: return true
        return stored == hashPin(profileId, pin)
    }

    fun clearLocalPin(profileId: Int) {
        prefs.edit().remove(localPinKey(profileId)).apply()
    }

    private fun localPinKey(profileId: Int) = "$KEY_LOCAL_PIN_PREFIX$profileId"

    private fun hashPin(profileId: Int, pin: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("shonti-pin:$profileId:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun setStatus(value: String) {
        prefs.edit().putString(KEY_STATUS, value.take(300)).apply()
        Log.d(TAG, "status $value")
    }

    /** The debrid manifest the QR pairing stored, or null on the free track. */
    var debridManifestUrl: String?
        get() = prefs.getString(KEY_DEBRID, null)?.takeIf { it.isNotBlank() }
        private set(value) {
            saveConnection(KEY_DEBRID, value, ShontiConnectionsBackup.DEBRID)
            connectionsTick.value++
        }

    /** Switch tracks (null = back to free) and re-apply right away. */
    suspend fun setDebridManifestUrl(url: String?): Boolean {
        debridManifestUrl = url
        // Signed in, linking debrid is an "update Shonti" on the account (owner 2026-12-08).
        return withContext(Dispatchers.IO) { runCatching { updateAccount() }.getOrDefault(false) }
    }

    /**
     * True when the built-in build (and its debrid track) is in charge: nobody is signed in, or the signed-in
     * account was empty when we first put the build into it.
     */
    suspend fun isBuiltInBuildActive(): Boolean =
        when (val state = authManager.authState.first { it !is AuthState.Loading }) {
            is AuthState.SignedOut -> true
            is AuthState.FullAccount -> prefs.getString(KEY_ACCOUNT_USER, null) == state.userId
            else -> false
        }

    data class Pairing(val code: String, val secret: String, val url: String, val expiresInSeconds: Int)

    sealed class PairingResult {
        data object Pending : PairingResult()
        data object Expired : PairingResult()
        data class Ready(val manifestUrl: String) : PairingResult()
        /** A Gemini key was linked on the phone; the site keeps the key and hands back its token. */
        data class SubsReady(val token: String) : PairingResult()
    }

    /** Token of the Gemini key the viewer linked by QR (our AI subtitles on their own key), or null. */
    var subsToken: String?
        get() = prefs.getString(KEY_SUBS_TOKEN, null)?.takeIf { it.isNotBlank() }
        private set(value) {
            saveConnection(KEY_SUBS_TOKEN, value, ShontiConnectionsBackup.GEMINI)
            connectionsTick.value++
        }

    /** Slots disconnected on this TV and not linked again ([ShontiConnectionsBackup]): a backup never fills them. */
    val disconnected: Set<String>
        get() = prefs.getStringSet(KEY_DISCONNECTED, emptySet()).orEmpty().toSet()

    /** Marks of the links that were disconnected or replaced: old copies of them leave the backup. */
    val goneConnections: Set<String>
        get() = prefs.getStringSet(KEY_GONE, emptySet()).orEmpty().toSet()

    /** One write for the link and its marks, so a TV switched off right after a disconnect still remembers it. */
    private fun saveConnection(key: String, value: String?, slot: String, onThisTv: Boolean = true) {
        val new = value?.takeIf { it.isNotBlank() }
        val old = prefs.getString(key, null)?.takeIf { it.isNotBlank() && it != new }
        val gone = goneConnections +
            setOfNotNull(old?.let { ShontiConnectionsBackup.mark(slot, it) }) -
            setOfNotNull(new?.let { ShontiConnectionsBackup.mark(slot, it) })
        prefs.edit()
            .putString(key, new.orEmpty())
            .putStringSet(KEY_DISCONNECTED, if (new == null && onThisTv) disconnected + slot else disconnected - slot)
            .putStringSet(KEY_GONE, gone)
            .apply()
    }

    private val connectionsTick = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Changes whenever the debrid link or the Gemini token changes (the connections backup follows it). */
    val connectionsChanged: kotlinx.coroutines.flow.StateFlow<Int> = connectionsTick

    /**
     * A connection from the backup ([ShontiAccountInstaller]) or one the install-to-account press just made. Only the
     * values given are set; nothing is applied here (the press, or the next refresh, applies them).
     */
    fun restoreConnections(debridManifestUrl: String?, subsToken: String?) {
        debridManifestUrl?.let { this.debridManifestUrl = it }
        subsToken?.let { this.subsToken = it }
    }

    suspend fun setSubsToken(token: String?): Boolean {
        val old = subsToken
        if (old != null && old != token) {
            // The site holds the key itself: it is deleted there too, now or at the next start with a network.
            prefs.edit().putStringSet(KEY_GEMINI_UNLINK, pendingGeminiUnlinks() + old).apply()
        }
        subsToken = token
        scope.launch { sendGeminiUnlinks() }
        return withContext(Dispatchers.IO) { runCatching { updateAccount() }.getOrDefault(false) }
    }

    private fun pendingGeminiUnlinks(): Set<String> = prefs.getStringSet(KEY_GEMINI_UNLINK, emptySet()).orEmpty().toSet()

    /** Deletes disconnected Gemini keys from the site; what fails is tried again at the next start. */
    suspend fun sendGeminiUnlinks() = withContext(Dispatchers.IO) {
        geminiMutex.withLock {
            for (token in pendingGeminiUnlinks()) {
                val (code, reply) = postGemini("unlink", token, keep = subsToken) ?: continue
                // 400: not a token the site knows how to delete, no use asking again.
                if (code != 400 && reply?.ok != true) continue
                prefs.edit().putStringSet(KEY_GEMINI_UNLINK, pendingGeminiUnlinks() - token).apply()
            }
        }
    }

    /**
     * Clears the Gemini token when its key was deleted on the site (disconnected on another device). It doesn't count
     * as a disconnect made on this TV: a key linked later on another device may still arrive. Nothing is applied; the
     * site already treats the old token as "no key".
     */
    suspend fun forgetDeletedGemini() = withContext(Dispatchers.IO) {
        val token = subsToken ?: return@withContext
        if (postGemini("status", token)?.second?.linked != false || subsToken != token) return@withContext
        saveConnection(KEY_SUBS_TOKEN, null, ShontiConnectionsBackup.GEMINI, onThisTv = false)
        connectionsTick.value++
    }

    private fun postGemini(op: String, token: String, keep: String? = null): Pair<Int, GeminiReply?>? {
        val body = com.google.gson.JsonObject().apply {
            addProperty("op", op)
            addProperty("token", token)
            keep?.let { addProperty("keep", it) }
        }
        val request = Request.Builder().url(GEMINI_URL)
            .post(gson.toJson(body).toRequestBody("application/json".toMediaType()))
            .header("User-Agent", "ShontiNuvio").build()
        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                response.code to runCatching { gson.fromJson(response.body?.string(), GeminiReply::class.java) }.getOrNull()
            }
        }.getOrNull()
    }

    /**
     * The Gemini key and debrid are kept once per TV; this decides whether every profile's add-ons get them
     * (re-applied when a profile opens) or only the profile they were linked on. On by default (owner 2026-12-18).
     */
    val shareAllProfiles: Boolean get() = prefs.getBoolean(KEY_SHARE_ALL_PROFILES, true)

    suspend fun setShareAllProfiles(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_SHARE_ALL_PROFILES, on).apply()
        if (!on) return true
        return withContext(Dispatchers.IO) { runCatching { applyIfSignedOut(force = true) }.getOrDefault(false) }
    }

    /** Titles and descriptions in Hebrew ("he", default unless the UI is English) or English ("en"). */
    val metaLanguage: String
        get() = prefs.getString(KEY_META_LANG, null)?.takeIf { it == "he" || it == "en" }
            ?: if (LocaleCache.localeTag.startsWith("en", ignoreCase = true)) "en" else "he"

    /**
     * ShontiNuvio (English mode, 2026-12-13): while the viewer never picked the titles language on the Shonti page,
     * it follows the app language. A build applied in Hebrew is reloaded once in English after the app is switched
     * to English (and back), so Shonti's rows and folders change language with the app.
     */
    private suspend fun followAppLanguage() {
        if (prefs.contains(KEY_META_LANG)) return
        // Only where the Shonti build is in use (applied here); an account that manages its own add-ons is left alone.
        if (lastStatus?.startsWith("ok:") != true) return
        val lang = metaLanguage
        if (prefs.getString(KEY_APPLIED_UI_LANG, "he") == lang) return
        if (updateAccount()) prefs.edit().putString(KEY_APPLIED_UI_LANG, lang).apply()
    }

    suspend fun setMetaLanguage(lang: String): Boolean {
        prefs.edit().putString(KEY_META_LANG, if (lang == "en") "en" else "he").apply()
        return withContext(Dispatchers.IO) { runCatching { updateAccount() }.getOrDefault(false) }
    }

    /** Anime catalogs on (Shonti Data + Anime, the default) or off (plain Shonti Data). */
    val animeEnabled: Boolean get() = prefs.getBoolean(KEY_ANIME, true)

    suspend fun setAnimeEnabled(enabled: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_ANIME, enabled).apply()
        return withContext(Dispatchers.IO) { runCatching { updateAccount() }.getOrDefault(false) }
    }

    /** Ask the site for a pairing code; the phone page behind [Pairing.url] hands back the debrid instance. */
    suspend fun startPairing(gemini: Boolean = false): Pairing? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(PAIR_URL)
            .post((if (gemini) "{\"kind\":\"gemini\"}" else "{}").toRequestBody("application/json".toMediaType()))
            .header("User-Agent", "ShontiNuvio").build()
        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val dto = gson.fromJson(response.body?.string(), PairDto::class.java) ?: return@use null
                if (dto.code.isBlank() || dto.secret.isBlank() || dto.url.isBlank()) null
                else Pairing(dto.code, dto.secret, dto.url, dto.expiresIn)
            }
        }.getOrNull()
    }

    suspend fun pollPairing(pairing: Pairing): PairingResult = withContext(Dispatchers.IO) {
        val body = httpGet("$PAIR_URL?code=${pairing.code}&secret=${pairing.secret}") ?: return@withContext PairingResult.Pending
        val dto = runCatching { gson.fromJson(body, PollDto::class.java) }.getOrNull() ?: return@withContext PairingResult.Pending
        when (dto.status) {
            "ready" -> when {
                !dto.subsToken.isNullOrBlank() -> PairingResult.SubsReady(dto.subsToken)
                !dto.manifestUrl.isNullOrBlank() -> PairingResult.Ready(dto.manifestUrl)
                else -> PairingResult.Pending
            }
            "expired" -> PairingResult.Expired
            else -> PairingResult.Pending
        }
    }

    /**
     * [accountAddons]: "update Shonti" in an account that keeps add-ons of its own ([updateAccount]); these are the
     * account's add-ons of ours that the build replaces. The account is not marked as built, so nothing changes
     * there again until the next press.
     */
    suspend fun applyIfSignedOut(force: Boolean = false, accountAddons: List<String>? = null): Boolean = mutex.withLock {
        val state = authManager.authState.first { it !is AuthState.Loading }
        val account = state as? AuthState.FullAccount
        // A kids profile inside an account that manages its own add-ons: the kids build goes into this profile only.
        val kidsInAccount = account != null && activeIsKids && prefs.getString(KEY_ACCOUNT_USER, null) != account.userId
        if (state !is AuthState.SignedOut && !kidsInAccount && (account == null || accountAddons == null)) {
            if (account == null || !accountTakesBuild(account)) {
                setStatus("account")
                return@withLock false
            }
        }

        val build = fetchBuild() ?: return@withLock false
        val wanted = build.addons.map { canonical(withKidsAge(it.url)) }.filter { it.isNotBlank() }
        if (wanted.isEmpty()) {
            setStatus("error:empty build")
            return@withLock false
        }

        val previous = readList(scopedKey(KEY_APPLIED)) + accountAddons.orEmpty()
        val repos = build.pluginRepos.orEmpty().map { it.url.trim() }.filter { it.startsWith("https://") }
        val signature = "${build.version}|${build.track}|${wanted.joinToString(",")}|${repos.joinToString(",")}"
        addonPreferences.ensureMigrated()
        val current = addonPreferences.installedAddonUrls.first().map(::canonical)
        // A sign-out wipes the profile's add-ons and collections after we may have written them, so
        // the stored signature alone is not proof: the add-ons must still be installed.
        val stillInstalled = wanted.all { url -> current.any { it.equals(url, true) } }
        // A kids profile shows only the kids build's folders. Ones that came from elsewhere (the account's grown-up
        // folders, or folders the profile had before it became a kids profile) mean the build must be applied again.
        val strayKidsFolders = activeIsKids && run {
            val ours = prefs.getStringSet(scopedKey(KEY_COLLECTION_IDS), null).orEmpty()
            collectionsDataStore.getCurrentCollections().any { it.id !in ours }
        }
        if (!force && stillInstalled && !strayKidsFolders && prefs.getString(scopedKey(KEY_SIGNATURE), null) == signature) {
            // First time into this account: the build may already be local (guest use), push it up once.
            val fresh = account != null && !kidsInAccount && prefs.getString(KEY_ACCOUNT_USER, null) != account.userId
            if (fresh && !pushToAccount(account!!)) return@withLock false
            setStatus("ok:${build.track}:${wanted.size}")
            return@withLock true
        }
        // First run: the stock defaults make way for ours. Later: only what we wrote before is replaced.
        val firstInAccount = account != null && accountAddons == null && !kidsInAccount &&
            prefs.getString(KEY_ACCOUNT_USER, null) != account.userId
        val ours = (if (firstInAccount) ACCOUNT_DEFAULTS else STOCK_DEFAULTS) + previous
        // In an account, the Shonti TV add-on always stays (owner 2026-12-11): the same account may be used on devices with
        // only the site build and no app of ours, and there it is the user's IPTV. Signed out, nothing else sees the list.
        val names = if (account != null && !kidsInAccount) addonNames() else emptyMap()
        fun keepsTv(url: String) = account != null && !kidsInAccount && isShontiTv(url, names[url.lowercase()])
        // The first time a profile of an account becomes a kids profile, the account's grown-up add-ons it held go.
        val kept = if (kidsInAccount && previous.isEmpty()) emptyList()
            else current.filter { url ->
                keepsTv(url) || (ours.none { it.equals(url, true) } && wanted.none { it.equals(url, true) })
            }
        // First with the list as it was: a linked debrid that went missing and comes back now is a new choice.
        switchOffExtraDebrid()
        addonPreferences.setAddonOrder(wanted + kept)
        switchOffExtraDebrid()

        applyCollections(build.collectionsUrl, keepLive = account != null && !kidsInAccount)
        applyPluginRepos(repos)
        hideFolderCatalogsFromHome(wanted)

        prefs.edit()
            .putString(scopedKey(KEY_APPLIED), gson.toJson(wanted))
            .putString(scopedKey(KEY_SIGNATURE), signature)
            .apply()
        val pushed = when {
            account == null -> true
            kidsInAccount || accountAddons != null -> pushProfileToAccount()
            else -> pushToAccount(account)
        }
        if (!pushed) return@withLock false
        setStatus("ok:${build.track}:${wanted.size}")
        true
    }

    /**
     * "Update Shonti" (owner 2026-12-08). Signed out, in a kids profile, or in an account the build was put into, it is
     * the usual refresh. In an account that keeps add-ons of its own, only on a press (or linking debrid / Gemini on
     * this TV): our add-ons in it (anything from shonti-nuvio.dev) are replaced with the current build, in the build's
     * order and ahead of the account's own add-ons, which stay as they were. The Shonti TV add-on and its live folders
     * stay in any account (owner 2026-12-11: users with only the site build keep their IPTV). Nuvio's stock Cinemeta
     * and OpenSubtitles make way, as in the built-in build. A personal AIOStreams from our site is the account's own
     * and stays; a second "Shonti Debrid" next to the one linked on this TV is switched off. The folders and plugin
     * repositories are updated too, and all of it is pushed to the account.
     */
    suspend fun updateAccount(): Boolean = withContext(Dispatchers.IO) {
        val account = authManager.authState.first { it !is AuthState.Loading } as? AuthState.FullAccount
        if (account == null || activeIsKids || prefs.getString(KEY_ACCOUNT_USER, null) == account.userId) {
            return@withContext applyIfSignedOut(force = true)
        }
        val ours = accountShontiAddons()
        val build = fetchBuild() ?: return@withContext false
        // The account's own AIOStreams instance (not one of the build's, not this TV's debrid) is theirs to keep.
        val keep = (build.addons.map { it.url } + listOfNotNull(debridManifestUrl)).mapNotNull(::instanceId).toSet()
        // A second "Shonti Debrid" next to the one linked on this TV is switched off in applyIfSignedOut ([switchOffExtraDebrid]).
        val replace = ours.filter { url -> instanceId(url)?.let { it in keep } ?: true }
        runCatching { applyIfSignedOut(force = true, accountAddons = replace) }.getOrDefault(false)
    }

    /**
     * On sign-in and the first time each profile of an account opens (owner 2026-12-08): nothing is installed or
     * updated. When the profile already has add-ons of ours, they are put first (Data, then our other catalogs, then
     * our sources) ahead of the account's own. A Shonti TV add-on stays, right after ours (owner 2026-12-11: users of
     * the site build without our app keep their IPTV on their other devices). Once per profile.
     */
    private suspend fun tidyAccountOnce(): Boolean = withContext(Dispatchers.IO) {
        val account = authManager.authState.first { it !is AuthState.Loading } as? AuthState.FullAccount
            ?: return@withContext false
        if (activeIsKids) return@withContext false
        val key = "${account.userId}:${profileManager.activeProfileId.value}"
        val tidied = prefs.getStringSet(KEY_TIDIED_ACCOUNTS, emptySet()).orEmpty().toSet()
        if (key in tidied) return@withContext false
        prefs.edit().putStringSet(KEY_TIDIED_ACCOUNTS, tidied + key).apply()
        mutex.withLock {
            addonPreferences.ensureMigrated()
            val current = addonPreferences.installedAddonUrls.first().map(::canonical)
            val names = addonNames()
            val tv = current.filter { isShontiTv(it, names[it.lowercase()]) }
            val ours = current.filter { isOurs(it) && it !in tv }
            if (ours.isEmpty()) return@withLock false
            val ordered = ours.withIndex().sortedWith(compareBy({ ourRank(it.value) }, { it.index })).map { it.value } +
                tv + current.filter { it !in ours && it !in tv }
            if (ordered == current) return@withLock true
            addonPreferences.setAddonOrder(ordered)
            val pushed = addonSyncService.pushToRemote()
            Log.d(TAG, "tidied account profile: ${ours.size} ours first, ${tv.size} Shonti TV kept, push=${pushed.isSuccess}")
            pushed.isSuccess
        }
    }

    /**
     * Switches off a second "Shonti Debrid" (a site install, or a link made on another device) next to the one linked on
     * this TV, and puts it last ([ShontiDebridDuplicates]). Returns whether something changed.
     */
    private suspend fun switchOffExtraDebrid(): Boolean {
        val linked = debridManifestUrl ?: return false
        val names = addonNames()
        val urls = addonPreferences.installedAddonUrls.first().map(::canonical)
        val enabled = addonPreferences.addonEnabledStates.first().mapKeys { canonical(it.key).lowercase() }
        val plan = ShontiDebridDuplicates.plan(
            urls, linked, readList(scopedKey(KEY_EXTRA_DEBRID)).toSet(), { enabled[it.lowercase()] ?: true },
        ) { names[it.lowercase()] }
        plan.on.forEach { addonPreferences.setAddonEnabled(it, true) }
        plan.off.forEach { addonPreferences.setAddonEnabled(it, false) }
        if (plan.off.isNotEmpty()) addonPreferences.setAddonOrder(urls - plan.off + plan.off)
        prefs.edit().putString(scopedKey(KEY_EXTRA_DEBRID), gson.toJson(plan.handled)).apply()
        return plan.on.isNotEmpty() || plan.off.isNotEmpty()
    }

    /**
     * The same at start and when a profile opens, in the account too (owner 2026-12-24): no press needed.
     */
    private suspend fun checkExtraDebrid() {
        if (debridManifestUrl == null) return
        // The names come from the manifests: without them nothing is switched off.
        kotlinx.coroutines.withTimeoutOrNull(NAMES_WAIT_MS) { addonRepository.installedAddonsLoaded.first { it } } ?: return
        mutex.withLock {
            addonPreferences.ensureMigrated()
            if (!switchOffExtraDebrid()) return@withLock
            val account = authManager.authState.first { it !is AuthState.Loading } is AuthState.FullAccount
            val pushed = !account || addonSyncService.pushToRemote().isSuccess
            Log.d(TAG, "extra Shonti Debrid switched off, push=$pushed")
        }
    }

    /**
     * The active profile's add-ons of ours that an update replaces. Never the Shonti TV add-on (owner 2026-12-11): the
     * account may be used with only the site build elsewhere, where it is the user's IPTV.
     */
    private suspend fun accountShontiAddons(): List<String> {
        addonPreferences.ensureMigrated()
        val names = addonNames()
        return addonPreferences.installedAddonUrls.first().map(::canonical)
            .filter { isOurs(it) && !isShontiTv(it, names[it.lowercase()]) }
    }

    private suspend fun addonNames(): Map<String, String> =
        runCatching { addonRepository.getInstalledAddons().first() }.getOrDefault(emptyList())
            .associate { canonical(it.baseUrl).lowercase() to it.name }

    /** Our add-ons in the build's order: Data (titles, catalogs) first, then the other catalogs, then the sources. */
    private fun ourRank(url: String): Int = when {
        url.contains("/shonti-data", true) -> 0
        url.contains("/aiostreams/", true) -> 3
        url.contains("/api/public/", true) -> 1
        else -> 2
    }

    /** An add-on the build brings to every device, or one a fresh install starts with: never the viewer's own. */
    fun managesAddon(url: String): Boolean {
        val plain = canonical(url)
        return isOurs(plain) || (STOCK_DEFAULTS + readList(scopedKey(KEY_APPLIED)) + listOfNotNull(debridManifestUrl))
            .any { canonical(it).equals(plain, true) }
    }

    /**
     * The add-ons the build's own folders were made for, or nothing for a folder the build did not write. The folders
     * can stay in a profile that does not have these add-ons (an account with add-ons but no folders).
     */
    fun addonUrlsForFolders(collectionId: String): List<String> {
        val ours = prefs.getStringSet(scopedKey(KEY_COLLECTION_IDS), null).orEmpty()
        return if (collectionId in ours) readList(scopedKey(KEY_APPLIED)) else emptyList()
    }

    /** Hosted on our site. */
    private fun isOurs(url: String): Boolean =
        runCatching { java.net.URI(url).host }.getOrNull()?.let { it.equals(SITE_HOST, true) || it.endsWith(".$SITE_HOST", true) } == true

    /** The old Shonti TV add-on (live channels), which the build no longer has: Live TV plays the playlist itself. */
    private fun isShontiTv(url: String, name: String?): Boolean =
        (url.contains("/shonti-tv", true) && !url.contains("/shonti-tv/sports", true)) ||
            (name != null && SHONTI_TV_NAME.containsMatchIn(name))

    /** The instance id in an AIOStreams address (".../stremio/<uuid>/..."), or null for anything else. */
    private fun instanceId(url: String): String? =
        if (!url.contains("/aiostreams/", true)) null
        else AIOSTREAMS_INSTANCE.find(url)?.groupValues?.get(1)?.lowercase()

    /**
     * A signed-in account takes the build when we already put it there, or when it is empty: none of its
     * add-ons is anything but the ones Nuvio starts every account with ([ACCOUNT_DEFAULTS]). An account with add-ons
     * of its own is never touched.
     */
    private suspend fun accountTakesBuild(account: AuthState.FullAccount): Boolean {
        if (prefs.getString(KEY_ACCOUNT_USER, null) == account.userId) return true
        val remote = addonSyncService.getRemoteAddonUrls().getOrElse {
            setStatus("error:${it.javaClass.simpleName}: ${it.message}")
            return false
        }.map(::canonical)
        val local = addonPreferences.installedAddonUrls.first().map(::canonical)
        val applied = readList(KEY_APPLIED)
        // The startup pull keeps local add-ons when the account has none, so the local list must be stock (or
        // ours from guest use) too: otherwise these are someone's own add-ons that have not been pushed yet.
        if (!nothingElse(remote + local, applied)) return false
        // Nothing of the user's in the account: the build may replace its list.
        addonSyncService.remoteListApplied()
        return true
    }

    /** Pushes the build into the signed-in account (add-ons, folders, plugin repositories) and remembers it. */
    private suspend fun pushToAccount(account: AuthState.FullAccount): Boolean {
        if (!pushProfileToAccount()) return false
        prefs.edit().putString(KEY_ACCOUNT_USER, account.userId).apply()
        return true
    }

    /**
     * Pushes the active profile's add-ons, folders and plugin repositories to the account. Alone (without marking the
     * account as built) for a kids profile in an account that keeps its own add-ons everywhere else.
     */
    private suspend fun pushProfileToAccount(): Boolean {
        val addons = addonSyncService.pushToRemote()
        collectionSyncService.pushToRemote()
        pluginSyncService.pushToRemote()
        if (addons.isFailure) {
            setStatus("error:${addons.exceptionOrNull()?.javaClass?.simpleName}: ${addons.exceptionOrNull()?.message}")
            return false
        }
        return true
    }

    /**
     * Our Data add-on lists every folder as a "collection" catalog too. Those are meant as folders, not as extra
     * home rows (the site install hides them the same way), so switch them off on Home. Runs only when the build is
     * (re)applied, so a row the user turns back on stays on until the build changes or is refreshed.
     */
    private suspend fun hideFolderCatalogsFromHome(wanted: List<String>) {
        val bases = wanted.map { it.removeSuffix("/manifest.json").trimEnd('/') }
        val ours = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
            addonRepository.getInstalledAddons().first { list ->
                bases.all { b -> list.any { it.baseUrl.trimEnd('/').equals(b, true) } }
            }
        }?.filter { a -> bases.any { it.equals(a.baseUrl.trimEnd('/'), true) } } ?: return
        val keys = ours.flatMap { addon ->
            addon.catalogs.filter { it.apiType.equals("collection", true) }
                .map { com.nuvio.tv.core.sync.homeCatalogKey(addon.id, it.apiType, it.id) }
        }.distinct()
        if (keys.isEmpty()) return
        val disabled = layoutPreferences.disabledHomeCatalogKeys.first()
        if (!disabled.containsAll(keys)) layoutPreferences.setDisabledHomeCatalogKeys((disabled + keys).distinct())
    }

    /** Adds our plugin repositories (Hebrew Fansubs etc.) and drops the ones we added that the build no longer lists. */
    private suspend fun applyPluginRepos(wanted: List<String>) {
        val previous = readList(KEY_PLUGIN_REPOS)
        val installed = runCatching { pluginManager.repositories.first() }.getOrDefault(emptyList())
        fun same(a: String, b: String) = a.trimEnd('/').equals(b.trimEnd('/'), true)
        for (old in previous.filter { p -> wanted.none { same(it, p) } }) {
            installed.firstOrNull { same(it.url, old) }?.let { runCatching { pluginManager.removeRepository(it.id) } }
        }
        for (url in wanted) {
            if (installed.any { same(it.url, url) }) continue
            pluginManager.addRepository(url).onFailure { Log.w(TAG, "plugin repo $url: ${it.message}") }
        }
        prefs.edit().putString(KEY_PLUGIN_REPOS, gson.toJson(wanted)).apply()
    }

    /**
     * [keepLive]: in an account, the live folders (Shonti TV's, from the site install) are never dropped (owner
     * 2026-12-11), since devices with only the site build and no app of ours still use them for IPTV.
     */
    private suspend fun applyCollections(url: String?, keepLive: Boolean = false) {
        if (url.isNullOrBlank()) return
        val json = httpGet(url) ?: return
        val imported = collectionsDataStore.importFromJson(json)
        if (imported.isEmpty()) return
        // Collections our previous build wrote and this one no longer has (e.g. the live folders once Shonti-TV left) go away.
        val importedIds = imported.map { it.id }.toSet()
        // Builds before this list was kept shipped the live folders: treat them as ours once.
        val previous = prefs.getStringSet(scopedKey(KEY_COLLECTION_IDS), null) ?: LEGACY_LIVE_COLLECTION_IDS
        val dropped = (previous - importedIds).filterNot { keepLive && isLiveCollection(it) }.toSet()
        // A kids profile keeps the kids build's folders only: nothing else in it is filtered by age.
        val current = if (activeIsKids) mutableListOf()
            else collectionsDataStore.getCurrentCollections().filterNot { it.id in dropped }.toMutableList()
        for (collection in imported) {
            val index = current.indexOfFirst { it.id == collection.id }
            val ordered = withSavedFolderOrder(collection)
            if (index >= 0) current[index] = ordered else current.add(ordered)
        }
        collectionsDataStore.setCollections(current)
        prefs.edit().putStringSet(scopedKey(KEY_COLLECTION_IDS), importedIds).apply()
    }

    private fun isLiveCollection(id: String): Boolean = id.startsWith("tv.") || id in LEGACY_LIVE_COLLECTION_IDS

    /** Long-press on a Home folder: move it within its row. The order survives later build refreshes. */
    suspend fun moveFolder(collectionId: String, folderId: String, delta: Int): Boolean {
        val current = collectionsDataStore.getCurrentCollections().toMutableList()
        val ci = current.indexOfFirst { it.id == collectionId }
        if (ci < 0) return false
        val folders = current[ci].folders.toMutableList()
        val from = folders.indexOfFirst { it.id == folderId }
        val to = from + delta
        if (from < 0 || to !in folders.indices) return false
        folders.add(to, folders.removeAt(from))
        current[ci] = current[ci].copy(folders = folders)
        collectionsDataStore.setCollections(current)
        val saved = savedFolderOrders().toMutableMap()
        saved[collectionId] = folders.map { it.id }
        prefs.edit().putString(KEY_FOLDER_ORDER, gson.toJson(saved)).apply()
        return true
    }

    private fun savedFolderOrders(): Map<String, List<String>> = runCatching {
        val raw = prefs.getString(KEY_FOLDER_ORDER, null) ?: return emptyMap()
        val type = object : com.google.gson.reflect.TypeToken<Map<String, List<String>>>() {}.type
        gson.fromJson<Map<String, List<String>>>(raw, type) ?: emptyMap()
    }.getOrDefault(emptyMap())

    private fun withSavedFolderOrder(collection: com.nuvio.tv.domain.model.Collection): com.nuvio.tv.domain.model.Collection {
        val order = savedFolderOrders()[collection.id] ?: return collection
        val rank = order.withIndex().associate { it.value to it.index }
        val sorted = collection.folders.withIndex()
            .sortedWith(compareBy({ rank[it.value.id] ?: (order.size + it.index) }, { it.index }))
            .map { it.value }
        return collection.copy(folders = sorted)
    }

    private fun fetchBuild(): BuildDto? {
        val lang = metaLanguage
        val debrid = debridManifestUrl
        val url = buildString {
            append(BUILD_URL).append("?lang=").append(lang)
            if (debrid != null) append("&debrid=").append(java.net.URLEncoder.encode(debrid, "UTF-8"))
            subsToken?.let { append("&subs=").append(java.net.URLEncoder.encode(it, "UTF-8")) }
            if (!animeEnabled) append("&anime=0")
            if (activeIsKids) append("&kids=1")
        }
        val body = try {
            okHttpClient.newCall(Request.Builder().url(url).header("User-Agent", "ShontiNuvio").build()).execute().use { response ->
                if (!response.isSuccessful) {
                    setStatus("error:HTTP ${response.code}")
                    return null
                }
                response.body?.string()
            }
        } catch (e: Exception) {
            setStatus("error:${e.javaClass.simpleName}: ${e.message}")
            return null
        } ?: return null
        return runCatching { gson.fromJson(body, BuildDto::class.java) }
            .onFailure { setStatus("error:bad response") }
            .getOrNull()
    }

    private fun httpGet(url: String): String? = runCatching {
        okHttpClient.newCall(Request.Builder().url(url).header("User-Agent", "ShontiNuvio").build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    private fun readList(key: String): List<String> = runCatching {
        gson.fromJson(prefs.getString(key, "[]"), Array<String>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    private fun canonical(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val queryStart = trimmed.indexOf('?')
        val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
        val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
        val clean = if (path.endsWith(MANIFEST, ignoreCase = true)) path.dropLast(MANIFEST.length).trimEnd('/') else path
        return clean + query
    }

    private data class BuildDto(
        @SerializedName("version") val version: Int = 0,
        @SerializedName("track") val track: String = "free",
        @SerializedName("addons") val addons: List<AddonDto> = emptyList(),
        @SerializedName("collectionsUrl") val collectionsUrl: String? = null,
        @SerializedName("pluginRepos") val pluginRepos: List<PluginRepoDto>? = null
    )

    private data class PluginRepoDto(
        @SerializedName("name") val name: String = "",
        @SerializedName("url") val url: String = ""
    )

    private data class PairDto(
        @SerializedName("code") val code: String = "",
        @SerializedName("secret") val secret: String = "",
        @SerializedName("url") val url: String = "",
        @SerializedName("expiresIn") val expiresIn: Int = 900
    )

    private data class PollDto(
        @SerializedName("status") val status: String = "pending",
        @SerializedName("manifestUrl") val manifestUrl: String? = null,
        @SerializedName("subsToken") val subsToken: String? = null
    )

    /** Fields the site did not send stay null: only a clear answer counts. */
    private data class GeminiReply(
        @SerializedName("ok") val ok: Boolean? = null,
        @SerializedName("linked") val linked: Boolean? = null
    )

    private data class AddonDto(
        @SerializedName("name") val name: String = "",
        @SerializedName("url") val url: String = ""
    )

    internal companion object {
        /** Every add-on the build put on this device, kids profiles included. */
        fun appliedAddonUrls(context: Context): List<String> =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
                .filterKeys { it == KEY_APPLIED || it.startsWith("${KEY_APPLIED}_kids") }
                .values.flatMap { saved ->
                    runCatching { Gson().fromJson(saved as String, Array<String>::class.java).toList() }.getOrDefault(emptyList())
                }

        const val TAG = "ShontiBuild"
        const val PREFS = "shonti_build"
        const val KEY_APPLIED = "applied_addon_urls"
        const val KEY_PLUGIN_REPOS = "applied_plugin_repos"
        const val KEY_FOLDER_ORDER = "user_folder_order"
        const val KEY_COLLECTION_IDS = "applied_collection_ids"
        private val LEGACY_LIVE_COLLECTION_IDS =
            setOf("tv.sports", "tv.israel", "tv.usa", "f9c11357-ff17-4b64-b24e-c037df6c9861")
        const val KEY_SUBS_TOKEN = "gemini_subs_token"
        const val KEY_SHARE_ALL_PROFILES = "connections_all_profiles"
        const val KEY_ANIME = "anime_enabled"
        const val KEY_META_LANG = "meta_language"
        private const val KEY_APPLIED_UI_LANG = "applied_ui_meta_language"
        const val KEY_SIGNATURE = "applied_signature"
        const val KEY_DEBRID = "debrid_manifest_url"
        const val KEY_EXTRA_DEBRID = "extra_debrid_switched_off"
        const val KEY_DISCONNECTED = "disconnected_connections"
        const val KEY_GONE = "disconnected_link_marks"
        const val KEY_GEMINI_UNLINK = "gemini_tokens_to_unlink"
        const val KEY_STATUS = "last_status"
        const val KEY_ACCOUNT_USER = "built_account_user_id"
        const val KEY_TIDIED_ACCOUNTS = "tidied_account_user_ids"
        const val SITE_HOST = "shonti-nuvio.dev"
        val SHONTI_TV_NAME = Regex("(?i)shonti[ _-]*(live[ _-]*)?tv")
        val AIOSTREAMS_INSTANCE = Regex("(?i)/stremio/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})")
        const val SIGN_IN_SETTLE_MS = 12_000L
        const val NAMES_WAIT_MS = 60_000L
        const val KEY_KIDS_PROFILES = "kids_profile_ids"
        const val KEY_KIDS_RELEASE = "kids_profile_release_ids"
        const val KEY_KIDS_AGE = "kids_profile_age_"
        private val KIDS_PG_CAP = Regex("([?&]contentrating=)PG(?=&|$)", RegexOption.IGNORE_CASE)
        const val KEY_LOCAL_PIN_PREFIX = "local_pin_"
        const val PROFILE_SWITCH_SETTLE_MS = 1_500L
        const val SIGN_OUT_SETTLE_MS = 4_000L
        const val WIPE_DEBOUNCE_MS = 5_000L
        val RETRY_DELAYS_MS = listOf(0L, 10_000L, 30_000L, 90_000L, 300_000L)
        const val MANIFEST = "/manifest.json"
        const val BUILD_URL = "https://shonti-nuvio.dev/api/public/app/build"
        const val PAIR_URL = "https://shonti-nuvio.dev/api/public/app/pair"
        const val GEMINI_URL = "https://shonti-nuvio.dev/api/public/app/gemini"
        val STOCK_DEFAULTS = setOf("https://v3-cinemeta.strem.io", "https://opensubtitles-v3.strem.io")

        /**
         * What Nuvio puts into a new account by itself: an account that holds nothing else is still an empty one. The
         * catalog add-on makes way for the build only the first time in an account; added again later, it stays.
         */
        val ACCOUNT_DEFAULTS = STOCK_DEFAULTS + "https://catalog.nuvio.tv"

        /** Whether [urls] (canonical) hold nothing the viewer added: only [ACCOUNT_DEFAULTS] and what we wrote. */
        fun nothingElse(urls: List<String>, applied: List<String>): Boolean =
            urls.all { url -> (ACCOUNT_DEFAULTS + applied).any { it.equals(url, true) } }
    }
}
