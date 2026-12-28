package com.nuvio.tv.shonti

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import com.nuvio.tv.domain.model.AuthState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ShontiAccountInstallerEntryPoint {
    fun shontiAccountInstaller(): ShontiAccountInstaller
}

/**
 * "התקן את שונטי לחשבונך" (owner 2026-12-19): one press in the app reads what this device already holds and puts the
 * Shonti build into the signed-in account to match it.
 *
 *  - Debrid: the Shonti Debrid linked by QR, else a key in the app's own Integrations screen (Real-Debrid, TorBox,
 *    Premiumize; the Nuvio account syncs these keys too), from which the site builds the same Shonti Debrid the /tv
 *    phone page builds (/api/public/app/debrid). No key: the free track.
 *  - Gemini: the key linked by QR (its token), so our AI subtitles run on the viewer's own key.
 *  - The account's own add-ons, folders and settings stay; Shonti's are replaced and put first ([ShontiBuildService.updateAccount]).
 *
 * It also keeps a BACKUP of the connections a new device would otherwise ask for again: the Trakt sign-in, the Shonti
 * Debrid link and the Gemini token. The backup rides the Nuvio account (profile settings feature [FEATURE]) and the
 * Google sync (section [GOOGLE_SECTION]), and is only ever restored into an EMPTY slot, so a device never loses a
 * sign-in of its own. Signing out of Trakt on a device removes it from the backup too, and so does disconnecting
 * debrid or Gemini ([ShontiConnectionsBackup]): they leave the backup of every profile and stay disconnected.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ShontiAccountInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    private val buildService: ShontiBuildService,
    private val authManager: AuthManager,
    private val profileManager: ProfileManager,
    private val factory: ProfileDataStoreFactory,
    private val debridSettings: DebridSettingsDataStore,
    private val traktAuth: TraktAuthDataStore,
    private val okHttpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val mutex = Mutex()
    private val backupKey = stringPreferencesKey(KEY_BACKUP)

    /** Trakt was signed in on this device during this run: a later sign-out is on purpose and clears the backup. */
    @Volatile private var traktSeenSignedIn = false

    data class Report(
        val signedIn: Boolean,
        /** "qr" = linked before, "app" = built now from the app's own key, null = free track. */
        val debridFrom: String?,
        val debridProvider: String?,
        /** A key was found but the site refused it ("bad-key", "not-premium", "build-failed", ...). */
        val debridProblem: String?,
        val gemini: Boolean,
        val trakt: Boolean,
        val ok: Boolean,
    )

    fun start() {
        scope.launch { runCatching { buildService.sendGeminiUnlinks() } }
        // Keep the backup current whenever this device's connections change.
        scope.launch {
            combine(
                traktAuth.state.map { it.isAuthenticated to it.refreshToken }.distinctUntilChanged(),
                buildService.connectionsChanged,
            ) { trakt, _ -> trakt }
                .debounce(BACKUP_DEBOUNCE_MS)
                .collect { (authenticated, _) ->
                    if (authenticated) traktSeenSignedIn = true
                    runCatching { backupNow(traktSignedOut = !authenticated && traktSeenSignedIn) }
                        .onFailure { Log.w(TAG, "backup failed", it) }
                    if (!authenticated) traktSeenSignedIn = false
                    runCatching { buildService.forgetDeletedGemini() }.onFailure { Log.w(TAG, "gemini check failed", it) }
                }
        }
        // A backup that arrives from the account (another device, a new install): fill what this device lacks.
        scope.launch {
            profileManager.activeProfileId
                .flatMapLatest { pid -> factory.get(pid, FEATURE).data.map { pid to it[backupKey].orEmpty() } }
                .distinctUntilChanged()
                .collect { (pid, json) ->
                    if (json.isBlank()) return@collect
                    runCatching {
                        restoreIfMissing(json)
                        // An old copy (another device, a profile not opened since) of what was disconnected here.
                        editBackup(pid) { ShontiConnectionsBackup.without(it, buildService.goneConnections) }
                    }
                }
        }
    }

    /** The button. */
    suspend fun installToAccount(): Report = withContext(Dispatchers.IO) {
        mutex.withLock {
            val signedIn = authManager.authState.first { it !is AuthState.Loading } is AuthState.FullAccount
            var debridFrom: String? = if (buildService.debridManifestUrl != null) "qr" else null
            var provider: String? = null
            var problem: String? = null
            if (debridFrom == null) {
                val s = debridSettings.settings.first()
                val key = listOf(
                    "realdebrid" to s.realDebridApiKey,
                    "torbox" to s.torboxApiKey,
                    "premiumize" to s.premiumizeApiKey,
                ).firstOrNull { it.second.isNotBlank() }
                if (key != null) {
                    provider = key.first
                    when (val built = buildDebrid(key.first, key.second.trim())) {
                        is Built.Ok -> {
                            buildService.restoreConnections(debridManifestUrl = built.manifestUrl, subsToken = null)
                            debridFrom = "app"
                        }
                        is Built.Failed -> problem = built.reason
                    }
                }
            }
            // Signed in: the account gets Shonti (its own add-ons stay). Signed out: the built-in build is refreshed.
            val ok = runCatching { buildService.updateAccount() }.getOrDefault(false)
            runCatching { backupNow(traktSignedOut = false) }
            Report(
                signedIn = signedIn,
                debridFrom = debridFrom,
                debridProvider = provider,
                debridProblem = problem,
                gemini = buildService.subsToken != null,
                trakt = traktAuth.getCurrentState().isAuthenticated,
                ok = ok,
            )
        }
    }

    // ---- Google sync (ReshapedSyncedSettings): read on the main thread, so it reads the cached copy ----------

    // Kept in SharedPreferences (read from memory after the first load), so the Google sync never sees an empty value
    // on start-up and stamps it over the account's backup.
    private val localPrefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private var cachedBackup: String
        get() = localPrefs.getString(KEY_BACKUP, "").orEmpty()
        set(value) { localPrefs.edit().putString(KEY_BACKUP, value).apply() }

    /** The backup as the Google sync stores it. */
    fun googleValue(): String = cachedBackup

    /** A backup the Google sync brought: fill what this device lacks. */
    fun fromGoogle(json: String) {
        if (json.isBlank() || json == cachedBackup) return
        scope.launch { runCatching { restoreIfMissing(json) } }
    }

    // ---- Backup / restore -----------------------------------------------------------------------------------

    private suspend fun backupNow(traktSignedOut: Boolean) {
        val pid = profileManager.activeProfileId.value
        val store = factory.get(pid, FEATURE)
        val old = parse(store.data.first()[backupKey].orEmpty()) ?: JsonObject()
        val gone = buildService.goneConnections
        val next = ShontiConnectionsBackup.without(old, gone).deepCopy()
        val trakt = traktAuth.getCurrentState(pid)
        when {
            trakt.isAuthenticated -> next.add("trakt", JsonObject().apply {
                addProperty("access_token", trakt.accessToken)
                addProperty("refresh_token", trakt.refreshToken)
                addProperty("token_type", trakt.tokenType ?: "bearer")
                addProperty("created_at", trakt.createdAt ?: 0L)
                addProperty("expires_in", trakt.expiresIn ?: 0)
                trakt.username?.let { addProperty("username", it) }
                trakt.userSlug?.let { addProperty("user_slug", it) }
            })
            traktSignedOut -> next.remove("trakt")
        }
        buildService.debridManifestUrl?.let { next.addProperty(ShontiConnectionsBackup.DEBRID, it) }
        buildService.subsToken?.let { next.addProperty(ShontiConnectionsBackup.GEMINI, it) }
        val json = gson.toJson(next)
        cachedBackup = json
        // The links are kept once per TV, so a disconnect holds for every profile's backup.
        if (gone.isNotEmpty()) {
            profileManager.profiles.value.map { it.id }.filter { it != pid }
                .forEach { id -> editBackup(id) { ShontiConnectionsBackup.without(it, gone) } }
        }
        if (old == next) return
        store.edit { it[backupKey] = json }
    }

    /** Rewrites the stored backup of [profileId] when [change] returns something else than what it was given. */
    private suspend fun editBackup(profileId: Int, change: (JsonObject) -> JsonObject) {
        val store = factory.get(profileId, FEATURE)
        val old = parse(store.data.first()[backupKey].orEmpty()) ?: return
        if (change(old) === old) return
        store.edit { prefs -> parse(prefs[backupKey].orEmpty())?.let { prefs[backupKey] = gson.toJson(change(it)) } }
    }

    private suspend fun restoreIfMissing(json: String) {
        val off = buildService.disconnected
        val gone = buildService.goneConnections
        val backup = parse(json)?.let { ShontiConnectionsBackup.without(it, gone) } ?: return
        cachedBackup = gson.toJson(backup)
        val pid = profileManager.activeProfileId.value
        val trakt = backup.getAsJsonObject("trakt")
        if (trakt != null && !traktAuth.getCurrentState(pid).isAuthenticated) {
            val access = trakt.str("access_token")
            val refresh = trakt.str("refresh_token")
            if (access != null && refresh != null) {
                traktAuth.saveToken(
                    TraktTokenResponseDto(
                        accessToken = access,
                        tokenType = trakt.str("token_type") ?: "bearer",
                        expiresIn = trakt.get("expires_in")?.asInt ?: 0,
                        refreshToken = refresh,
                        createdAt = trakt.get("created_at")?.asLong ?: 0L,
                    ),
                )
                traktAuth.saveUser(trakt.str("username"), trakt.str("user_slug"))
                Log.d(TAG, "Trakt sign-in restored from the backup")
            }
        }
        val debrid = ShontiConnectionsBackup.toRestore(backup, ShontiConnectionsBackup.DEBRID, buildService.debridManifestUrl, off, gone)
        val gemini = ShontiConnectionsBackup.toRestore(backup, ShontiConnectionsBackup.GEMINI, buildService.subsToken, off, gone)
        if (debrid != null || gemini != null) {
            buildService.restoreConnections(debridManifestUrl = debrid, subsToken = gemini)
            Log.d(TAG, "Shonti connections restored from the backup (debrid=${debrid != null}, gemini=${gemini != null})")
        }
    }

    private fun parse(json: String): JsonObject? =
        runCatching { JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()

    private fun JsonObject.str(name: String): String? = ShontiConnectionsBackup.text(this, name)

    // ---- Site -----------------------------------------------------------------------------------------------

    private sealed class Built {
        data class Ok(val manifestUrl: String) : Built()
        data class Failed(val reason: String) : Built()
    }

    private data class DebridDto(val ok: Boolean = false, val manifestUrl: String? = null, val reason: String? = null)

    private fun buildDebrid(provider: String, key: String): Built {
        val body = JsonObject().apply {
            addProperty("provider", provider)
            addProperty("key", key)
            addProperty("lang", buildService.metaLanguage)
            buildService.subsToken?.let { addProperty("subs", it) }
        }
        val request = Request.Builder().url(DEBRID_URL)
            .post(gson.toJson(body).toRequestBody("application/json".toMediaType()))
            .header("User-Agent", "ShontiNuvio").build()
        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                val dto = runCatching { gson.fromJson(response.body?.string(), DebridDto::class.java) }.getOrNull()
                if (dto?.ok == true && !dto.manifestUrl.isNullOrBlank()) Built.Ok(dto.manifestUrl)
                else Built.Failed(dto?.reason ?: "http-${response.code}")
            }
        }.getOrElse { Built.Failed("network") }
    }

    companion object {
        private const val TAG = "ShontiAccountInstall"
        /** Profile settings feature synced with the Nuvio account (ProfileSettingsSyncService.syncedFeatures). */
        const val FEATURE = "shonti_connections"
        const val GOOGLE_SECTION = "settings/connections"
        private const val KEY_BACKUP = "backup"
        private const val PREFS = "shonti_connections_backup"
        private const val BACKUP_DEBOUNCE_MS = 3_000L
        private const val DEBRID_URL = "https://shonti-nuvio.dev/api/public/app/debrid"
    }
}
