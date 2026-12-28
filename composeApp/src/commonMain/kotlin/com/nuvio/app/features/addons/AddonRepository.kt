package com.nuvio.app.features.addons

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.sync.putSyncOriginClientId
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.shonti.ShontiBuildService
import com.nuvio.app.shonti.ShontiStorage
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

@Serializable
private data class AddonRow(
    val url: String,
    val name: String? = null,
    val enabled: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0,
)

private const val ADDON_PUSH_DEBOUNCE_MS = 500L
private const val KEY_ACCOUNT_LISTS_READ = "account_addon_lists_read"
private const val KEY_PENDING_EDITS = "account_addon_pending_edits"

internal fun shouldPushAddonsToServer(authState: AuthState): Boolean =
    authState is AuthState.Authenticated && !authState.isAnonymous

object AddonRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("AddonRepository")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _uiState = MutableStateFlow(AddonsUiState())
    val uiState: StateFlow<AddonsUiState> = _uiState.asStateFlow()

    private var initialized = false
    private var pulledFromServer = false
    private var currentProfileId: Int = 1
    private val activeRefreshJobs = AddonRefreshJobs()
    private val pushJobsByProfile = mutableMapOf<Int, Job>()
    /** Reading the account's list and replacing it never overlap. */
    private val accountListMutex = Mutex()
    private val pendingEdits = PendingAddonEdits(
        load = { ShontiStorage.getString(KEY_PENDING_EDITS) },
        save = { ShontiStorage.putString(KEY_PENDING_EDITS, it) },
    )
    /** Profiles whose whole list has to be sent (the Shonti build was put in); an edit alone doesn't replace that. */
    private val wholeListProfiles = MutableStateFlow<Set<Int>>(emptySet())

    fun initialize() {
        val effectiveProfileId = resolveEffectiveProfileId(ProfileRepository.activeProfileId)
        if (initialized) return
        initialized = true
        currentProfileId = effectiveProfileId
        log.d { "initialize() — loading local addons for profile $currentProfileId" }

        val storedUrls = dedupeManifestUrls(AddonStorage.loadInstalledAddonUrls(currentProfileId))
        val enabledByUrl = loadLocalEnabledStates()
        log.d { "initialize() — local addon count: ${storedUrls.size}" }
        InAppLogger.info("Addons/Repository", "initialize profile=$currentProfileId localAddons=${storedUrls.size}")
        if (storedUrls.isEmpty()) return

        val existingByUrl = _uiState.value.addons.associateBy(ManagedAddon::manifestUrl)
        _uiState.value = AddonsUiState(
            addons = storedUrls.map { manifestUrl ->
                existingByUrl[manifestUrl].toPendingAddon(
                    manifestUrl = manifestUrl,
                    enabled = enabledByUrl[manifestUrl],
                )
            },
        )

        storedUrls.forEach { manifestUrl ->
            val existing = existingByUrl[manifestUrl]
            val addon = _uiState.value.addons.firstOrNull { it.manifestUrl == manifestUrl }
            if (addon?.enabled == true && (existing == null || (addon.manifest == null && !addon.isRefreshing))) {
                refreshAddon(manifestUrl)
            }
        }
    }

    fun onProfileChanged(profileId: Int) {
        val effectiveProfileId = resolveEffectiveProfileId(profileId)
        if (effectiveProfileId == currentProfileId && initialized) return
        InAppLogger.info(
            "Addons/Repository",
            "profile changed requested=$profileId effective=$effectiveProfileId previous=$currentProfileId",
        )
        activeRefreshJobs.cancelAll()
        currentProfileId = effectiveProfileId
        initialized = false
        pulledFromServer = false
        _uiState.value = AddonsUiState()
    }

    fun clearLocalState() {
        InAppLogger.info("Addons/Repository", "clear local in-memory state")
        activeRefreshJobs.cancelAll()
        pushJobsByProfile.values.forEach(Job::cancel)
        pushJobsByProfile.clear()
        ShontiStorage.putString(KEY_ACCOUNT_LISTS_READ, null)
        pendingEdits.clear()
        wholeListProfiles.value = emptySet()
        currentProfileId = 1
        initialized = false
        pulledFromServer = false
        _uiState.value = AddonsUiState()
    }

    suspend fun pullFromServer(profileId: Int) {
        currentProfileId = resolveEffectiveProfileId(profileId)
        accountListMutex.withLock { pullAccountList(profileId) }
    }

    private suspend fun pullAccountList(profileId: Int) {
        val targetProfileId = currentProfileId
        val targetUserId = signedInUserId()
        log.i { "pullFromServer() — profileId=$profileId, initialized=$initialized, pulledFromServer=$pulledFromServer" }
        InAppLogger.info("Addons/Repository", "pullFromServer profile=$currentProfileId initialized=$initialized pulled=$pulledFromServer")
        runCatching {
            val rows = SupabaseProvider.client.postgrest
                .from("addons")
                .select {
                    filter { eq("profile_id", targetProfileId) }
                    order("sort_order", Order.ASCENDING)
                }
                .decodeList<AddonRow>()

            val readUserId = signedInUserId()
            if (currentProfileId != targetProfileId || readUserId != targetUserId) return
            val rowsByUrl = linkedMapOf<String, AddonRow>()
            rows.forEach { row ->
                val manifestUrl = ensureManifestSuffix(row.url)
                if (!rowsByUrl.containsKey(manifestUrl)) {
                    rowsByUrl[manifestUrl] = row.copy(url = manifestUrl)
                }
            }

            val urls = rowsByUrl.keys.toList()
            log.i { "pullFromServer() — server returned ${rows.size} addons" }
            InAppLogger.info("Addons/Repository", "pullFromServer serverRows=${rows.size} uniqueUrls=${urls.size}")
            urls.forEachIndexed { i, u -> log.d { "  server[$i]: $u" } }

            // Made here, not in the account yet.
            val unsent = pendingEdits.of(targetProfileId, readUserId)
            val sending = targetProfileId in pushJobsByProfile
            if (urls.isEmpty() && !pulledFromServer) {
                val localUrls = dedupeManifestUrls(AddonStorage.loadInstalledAddonUrls(currentProfileId))
                log.i { "pullFromServer() — server empty, local has ${localUrls.size} addons" }
                if (localUrls.isNotEmpty()) {
                    log.i { "pullFromServer() — migrating local addons to server for profile $currentProfileId" }
                    initialize()
                    pulledFromServer = true
                    val enabledByUrl = loadLocalEnabledStates()
                    val addons = localUrls.mapIndexed { index, addonUrl ->
                        val manifestUrl = ensureManifestSuffix(addonUrl)
                        AddonPushItem(
                            url = manifestUrl,
                            name = _uiState.value.addons
                                .find { it.manifestUrl == manifestUrl }?.manifest?.name ?: "",
                            enabled = enabledByUrl[manifestUrl]
                                ?: _uiState.value.addons.find { it.manifestUrl == manifestUrl }?.enabled
                                ?: true,
                            sortOrder = index,
                        )
                    }
                    val params = buildJsonObject {
                        put("p_profile_id", currentProfileId)
                        put("p_addons", json.encodeToJsonElement(addons))
                        putSyncOriginClientId()
                    }
                    SupabaseProvider.client.postgrest.rpc("sync_push_addons", params)
                    markAccountListRead(currentProfileId, readUserId)
                    if (readUserId != null) pendingEdits.sent(targetProfileId, readUserId, unsent.size)
                    log.i { "pullFromServer() — migration push done (${addons.size} addons)" }
                    InAppLogger.info("Addons/Repository", "migrated local addons to server count=${addons.size}")
                    return
                }
            }

            if (urls.isEmpty()) {
                val localUrls = dedupeManifestUrls(AddonStorage.loadInstalledAddonUrls(currentProfileId))
                if (localUrls.isNotEmpty()) {
                    log.w { "pullFromServer() — remote empty while local has ${localUrls.size} addons; preserving local addons" }
                    val enabledByUrl = loadLocalEnabledStates()
                    val existingByUrl = _uiState.value.addons.associateBy(ManagedAddon::manifestUrl)
                    _uiState.value = AddonsUiState(
                        addons = localUrls.map { url ->
                            existingByUrl[url].toPendingAddon(
                                manifestUrl = url,
                                enabled = enabledByUrl[url],
                            )
                        },
                    )
                    persist()
                    localUrls.forEach { url ->
                        val existing = existingByUrl[url]
                        val addon = _uiState.value.addons.firstOrNull { it.manifestUrl == url }
                        if (addon?.enabled == true && (existing == null || (addon.manifest == null && !addon.isRefreshing))) {
                            refreshAddon(url)
                        }
                    }
                    pulledFromServer = true
                    initialized = true
                    markAccountListRead(currentProfileId, readUserId)
                    if (unsent.isNotEmpty() && !sending) pushToServer(wholeList = false)
                    return
                }
            }

            // Changes made here that the account doesn't have yet go on top of its list, and are sent.
            val edits = pendingEdits.of(targetProfileId, readUserId)
            if (!sending) wholeListProfiles.update { it - targetProfileId }
            applyAccountList(rowsByUrl.values.map(::toPushItem).withEdits(edits))
            pulledFromServer = true
            initialized = true
            markAccountListRead(currentProfileId, readUserId)
            log.i { "pullFromServer() — applied ${urls.size} addons to state" }
            InAppLogger.info("Addons/Repository", "pullFromServer applied=${urls.size} edits=${edits.size}")
            if (edits.isNotEmpty() && !sending) pushToServer(wholeList = false)
        }.onFailure { e ->
            log.e(e) { "pullFromServer() — FAILED" }
            InAppLogger.error("Addons/Repository", "pullFromServer failed: ${InAppLogger.throwableSummary(e)}")
        }
    }

    private fun toPushItem(row: AddonRow) =
        AddonPushItem(url = ensureManifestSuffix(row.url), name = row.name.orEmpty(), enabled = row.enabled)

    /** Shows and keeps [addons], loading the ones that are new here. */
    private fun applyAccountList(addons: List<AddonPushItem>) {
        val existingByUrl = _uiState.value.addons.associateBy(ManagedAddon::manifestUrl)
        _uiState.value = AddonsUiState(
            addons = addons.map { addon ->
                existingByUrl[addon.url].toPendingAddon(
                    manifestUrl = addon.url,
                    userSetName = addon.name.takeIf { it.isNotBlank() },
                    enabled = addon.enabled,
                )
            },
        )
        persist()
        addons.forEach { (url) ->
            val existing = existingByUrl[url]
            val addon = _uiState.value.addons.firstOrNull { it.manifestUrl == url }
            if (addon?.enabled == true && (existing == null || (addon.manifest == null && !existing.isRefreshing))) {
                refreshAddon(url)
            }
        }
    }

    suspend fun awaitManifestsLoaded() {
        if (_uiState.value.addons.isEmpty()) return
        uiState.first { state ->
            state.addons.isEmpty() ||
                state.addons.any { it.manifest != null } ||
                state.addons.none { it.isRefreshing }
        }
    }

    private val _pendingTrackingConsent = MutableStateFlow<AddonManifest?>(null)
    val pendingTrackingConsent: StateFlow<AddonManifest?> = _pendingTrackingConsent.asStateFlow()

    fun requestTrackingConsent(manifest: AddonManifest) {
        _pendingTrackingConsent.value = manifest
    }

    fun dismissTrackingConsent() {
        _pendingTrackingConsent.value = null
    }

    private val _pendingLinkInstall = MutableStateFlow<AddonManifest?>(null)

    /** An add-on that a stremio:// or nuvio:// link asked for, waiting for the user to say yes. */
    val pendingLinkInstall: StateFlow<AddonManifest?> = _pendingLinkInstall.asStateFlow()

    fun requestLinkInstall(manifest: AddonManifest) {
        _pendingLinkInstall.value = manifest
    }

    fun dismissLinkInstall() {
        _pendingLinkInstall.value = null
    }

    /** The user said yes to a link's add-on. Tracking add-ons still ask for their own consent. */
    suspend fun installFromLink(manifest: AddonManifest): AddAddonResult {
        _pendingLinkInstall.value = null
        if (manifest.isTrackingAddon) return AddAddonResult.TrackingConsentRequired(manifest)
        return installWithTrackingConsent(manifest)
    }

    suspend fun installWithTrackingConsent(manifest: AddonManifest): AddAddonResult {
        _pendingTrackingConsent.value = null
        if (isUsingPrimaryAddonsFromSecondaryProfile()) {
            return AddAddonResult.Error(getString(Res.string.profile_primary_addons_required))
        }
        if (_uiState.value.addons.any { it.manifestUrl == manifest.transportUrl }) {
            return AddAddonResult.Error(getString(Res.string.addon_already_installed))
        }
        return installManifest(manifest.transportUrl, manifest)
    }

    /**
     * [fromLink]: the address came from a stremio:// or nuvio:// link, which any website or app can open. The
     * manifest is loaded but nothing is installed until the user confirms.
     */
    suspend fun addAddon(rawUrl: String, fromLink: Boolean = false): AddAddonResult {
        if (isUsingPrimaryAddonsFromSecondaryProfile()) {
            InAppLogger.warn("Addons/Repository", "addAddon blocked because active profile uses primary addons")
            return AddAddonResult.Error(getString(Res.string.profile_primary_addons_required))
        }
        log.i { "addAddon() — rawUrl=$rawUrl" }
        InAppLogger.info("Addons/Repository", "addAddon rawUrl=${InAppLogger.redactUrl(rawUrl)}")
        val manifestUrl = try {
            normalizeManifestUrl(rawUrl)
        } catch (error: IllegalArgumentException) {
            InAppLogger.warn(
                "Addons/Repository",
                "addAddon invalid url=${InAppLogger.redactUrl(rawUrl)} error=${error.message.orEmpty()}",
            )
            return AddAddonResult.Error(error.message ?: getString(Res.string.addon_invalid_url))
        }
        InAppLogger.debug("Addons/Repository", "addAddon normalized=${InAppLogger.redactUrl(manifestUrl)}")

        if (_uiState.value.addons.any { it.manifestUrl == manifestUrl }) {
            InAppLogger.warn("Addons/Repository", "addAddon duplicate url=${InAppLogger.redactUrl(manifestUrl)}")
            return AddAddonResult.Error(getString(Res.string.addon_already_installed))
        }

        val manifest = try {
            withContext(Dispatchers.Default) {
                InAppLogger.info("Addons/Manifest", "GET ${InAppLogger.redactUrl(manifestUrl)} reason=add")
                val payload = fetchAddonResponseText(manifestUrl)
                InAppLogger.info("Addons/Manifest", "GET ${InAppLogger.redactUrl(manifestUrl)} ok chars=${payload.length} reason=add")
                AddonManifestParser.parse(
                    manifestUrl = manifestUrl,
                    payload = payload,
                )
            }
        } catch (error: Throwable) {
            InAppLogger.error("Addons/Manifest", "GET ${InAppLogger.redactUrl(manifestUrl)} failed reason=add: ${InAppLogger.throwableSummary(error)}")
            return AddAddonResult.Error(error.message ?: getString(Res.string.addon_load_manifest_failed))
        }

        if (fromLink) {
            return AddAddonResult.LinkConfirmationRequired(manifest)
        }
        if (manifest.isTrackingAddon) {
            return AddAddonResult.TrackingConsentRequired(manifest)
        }
        return installManifest(manifestUrl, manifest)
    }

    private fun installManifest(manifestUrl: String, manifest: AddonManifest): AddAddonResult {
        _uiState.update { current ->
            current.copy(
                addons = current.addons + ManagedAddon(
                    manifestUrl = manifestUrl,
                    manifest = manifest,
                    isRefreshing = false,
                    errorMessage = null,
                ),
            )
        }
        edited(AddonEdit.Install(manifestUrl, manifest.name))
        InAppLogger.info("Addons/Repository", "addAddon success name=${manifest.name} url=${InAppLogger.redactUrl(manifestUrl)}")
        return AddAddonResult.Success(manifest)
    }

    /**
     * ShontiNuvio built-in build: sets the installed add-ons to [urls] in that order (normalized to manifest URLs),
     * keeping what is already loaded and fetching the new ones. Used only while no Nuvio account is signed in.
     */
    internal fun shontiSetAddons(urls: List<String>) {
        initialize()
        val wanted = dedupeManifestUrls(urls.mapNotNull { runCatching { normalizeManifestUrl(it) }.getOrNull() })
        val existingByUrl = _uiState.value.addons.associateBy(ManagedAddon::manifestUrl)
        if (_uiState.value.addons.map { it.manifestUrl } == wanted) return
        _uiState.value = AddonsUiState(
            addons = wanted.map { url -> existingByUrl[url] ?: existingByUrl[url].toPendingAddon(manifestUrl = url, enabled = true) },
        )
        persist()
        wanted.filter { existingByUrl[it]?.manifest == null }.forEach { refreshAddon(it) }
        pushToServer(wholeList = true)
        InAppLogger.info("Addons/Repository", "shonti build set addons=${wanted.size}")
    }

    internal fun shontiNormalize(url: String): String? = runCatching { normalizeManifestUrl(url) }.getOrNull()

    /** ShontiNuvio: push the current list to the signed-in account now (after the build went into an empty one). */
    internal fun shontiPushNow() = pushToServer(wholeList = true)

    /** ShontiNuvio: the add-on URLs the signed-in account holds for the active profile (to spot an empty account). */
    internal suspend fun shontiRemoteAddonUrls(): List<String> =
        fetchAccountRows(currentProfileId).map { ensureManifestSuffix(it.url) }

    /** ShontiNuvio: the account has nothing of the user's own, so the build may replace its list. */
    internal fun shontiAccountIsOurs() = markAccountListRead(currentProfileId, signedInUserId())

    private suspend fun fetchAccountRows(profileId: Int): List<AddonRow> =
        SupabaseProvider.client.postgrest
            .from("addons")
            .select {
                filter { eq("profile_id", profileId) }
                order("sort_order", Order.ASCENDING)
            }
            .decodeList<AddonRow>()

    private fun signedInUserId(): String? = (AuthRepository.state.value as? AuthState.Authenticated)?.userId

    private fun accountListWasRead(profileId: Int, userId: String): Boolean =
        profileId in AccountListsRead.restore(ShontiStorage.getString(KEY_ACCOUNT_LISTS_READ), userId).profileIds

    /** From here on a push may replace the account's list: this phone holds it. Cleared on sign-out. */
    private fun markAccountListRead(profileId: Int, userId: String?) {
        if (userId == null || userId != signedInUserId() || accountListWasRead(profileId, userId)) return
        val read = AccountListsRead.restore(ShontiStorage.getString(KEY_ACCOUNT_LISTS_READ), userId)
        ShontiStorage.putString(KEY_ACCOUNT_LISTS_READ, read.copy(profileIds = read.profileIds + profileId).saved())
    }

    fun removeAddon(manifestUrl: String) {
        if (isUsingPrimaryAddonsFromSecondaryProfile()) {
            InAppLogger.warn("Addons/Repository", "removeAddon blocked because active profile uses primary addons")
            return
        }
        log.i { "removeAddon() — $manifestUrl" }
        var changed = false
        _uiState.update { current ->
            val updatedAddons = current.addons.filterNot { it.manifestUrl == manifestUrl }
            changed = updatedAddons.size != current.addons.size
            if (changed) current.copy(addons = updatedAddons) else current
        }
        InAppLogger.info("Addons/Repository", "removeAddon removed=$changed url=${InAppLogger.redactUrl(manifestUrl)}")
        if (!changed) return
        edited(AddonEdit.Remove(manifestUrl))
    }

    fun moveAddon(fromIndex: Int, toIndex: Int): Boolean {
        if (isUsingPrimaryAddonsFromSecondaryProfile()) return false
        var move: AddonEdit.Move? = null
        _uiState.update { current ->
            val addons = current.addons
            if (
                fromIndex !in addons.indices ||
                toIndex !in addons.indices ||
                fromIndex == toIndex
            ) {
                InAppLogger.debug(
                    "Addons/Repository",
                    "moveAddon ignored from=$fromIndex to=$toIndex count=${addons.size}",
                )
                return@update current
            }

            val reordered = addons.toMutableList()
            val movingAddon = reordered.removeAt(fromIndex)
            reordered.add(toIndex, movingAddon)
            move = AddonEdit.Move(movingAddon.manifestUrl, addons[toIndex].manifestUrl, after = fromIndex < toIndex)
            current.copy(addons = reordered)
        }
        edited(move ?: return false)
        return true
    }

    fun setAddonEnabled(manifestUrl: String, enabled: Boolean) {
        if (isUsingPrimaryAddonsFromSecondaryProfile()) {
            InAppLogger.warn("Addons/Repository", "setAddonEnabled blocked because active profile uses primary addons")
            return
        }
        var changed = false
        var shouldRefresh = false
        _uiState.update { current ->
            current.copy(
                addons = current.addons.map { addon ->
                    if (addon.manifestUrl != manifestUrl || addon.enabled == enabled) {
                        addon
                    } else {
                        changed = true
                        shouldRefresh = enabled && addon.manifest == null && !addon.isRefreshing
                        addon.copy(enabled = enabled)
                    }
                },
            )
        }
        InAppLogger.info(
            "Addons/Repository",
            "setAddonEnabled enabled=$enabled changed=$changed shouldRefresh=$shouldRefresh url=${InAppLogger.redactUrl(manifestUrl)}",
        )
        if (!changed) return
        edited(AddonEdit.SetEnabled(manifestUrl, enabled))
        if (shouldRefresh) {
            refreshAddon(manifestUrl)
        }
    }

    fun refreshAll() {
        val enabledAddons = _uiState.value.addons.filter { it.enabled }.distinctBy { it.manifestUrl }
        InAppLogger.info("Addons/Repository", "refreshAll enabledCount=${enabledAddons.size}")
        enabledAddons.forEach { addon ->
            refreshAddon(
                manifestUrl = addon.manifestUrl,
                forceRefresh = true,
            )
        }
    }

    /**
     * Shonti: loads again only the add-ons whose manifest never arrived, for example because the app was opened
     * without internet. Nothing else asks for them again until the next start, so their catalogs stayed "not found".
     */
    fun retryMissingManifests() {
        val missing = _uiState.value.addons.missingManifestUrls()
        if (missing.isEmpty()) return
        InAppLogger.info("Addons/Repository", "retryMissingManifests count=${missing.size}")
        missing.forEach { manifestUrl -> refreshAddon(manifestUrl) }
    }

    fun refreshAddon(
        manifestUrl: String,
        forceRefresh: Boolean = false,
    ) {
        val refreshJob = scope.launch(start = CoroutineStart.LAZY) {
            val context = currentCoroutineContext()
            val job = context.job
            markRefreshing(manifestUrl, job)
            val result = runCatching {
                val payload = fetchAddonResponseText(
                    url = manifestUrl,
                    forceRefresh = forceRefresh,
                )
                AddonManifestParser.parse(
                    manifestUrl = manifestUrl,
                    payload = payload,
                )
            }

            context.ensureActive()
            _uiState.update { current ->
                if (!activeRefreshJobs.isCurrent(manifestUrl, job)) return@update current
                current.copy(
                    addons = current.addons.map { addon ->
                        if (addon.manifestUrl != manifestUrl) {
                            addon
                        } else {
                            result.fold(
                                onSuccess = { manifest ->
                                    InAppLogger.info("Addons/Manifest", "refresh success name=${manifest.name} url=${InAppLogger.redactUrl(manifestUrl)}")
                                    addon.copy(
                                        manifest = manifest,
                                        isRefreshing = false,
                                        errorMessage = null,
                                    )
                                },
                                onFailure = { error ->
                                    InAppLogger.error("Addons/Manifest", "refresh failed url=${InAppLogger.redactUrl(manifestUrl)}: ${InAppLogger.throwableSummary(error)}")
                                    addon.copy(
                                        isRefreshing = false,
                                        errorMessage = error.message ?: getString(Res.string.addon_load_manifest_failed),
                                    )
                                },
                            )
                        }
                    },
                )
            }
        }
        activeRefreshJobs.start(manifestUrl, refreshJob)
    }

    /** Keeps a change the user made, and sends it to the account. */
    private fun edited(edit: AddonEdit) {
        persist()
        if (shouldPushAddonsToServer(AuthRepository.state.value)) {
            signedInUserId()?.let { userId -> pendingEdits.add(currentProfileId, userId, edit) }
        }
        pushToServer(wholeList = false)
    }

    /** Sends the changes that didn't reach the account, for example because there was no internet. */
    internal fun retryPendingEdits() {
        val profileId = currentProfileId
        if (profileId in pushJobsByProfile || pendingEdits.of(profileId, signedInUserId()).isEmpty()) return
        pushToServer(wholeList = false)
    }

    /** [wholeList]: this phone's list replaces the account's; otherwise only the user's own changes are made to it. */
    private fun pushToServer(wholeList: Boolean) {
        if (isUsingPrimaryAddonsFromSecondaryProfile()) return
        if (!shouldPushAddonsToServer(AuthRepository.state.value)) {
            log.d { "pushToServer() — skipped: registered authenticated session required" }
            return
        }
        val profileId = currentProfileId
        val userId = signedInUserId() ?: return
        if (wholeList) wholeListProfiles.update { it + profileId }
        // Checked with the list, not after the wait: the account may be read in between, and this list is older.
        val accountRead = accountListWasRead(profileId, userId)
        val localAddons = _uiState.value.addons
            .distinctBy { it.manifestUrl }
            .mapIndexed { index, addon ->
                AddonPushItem(
                    url = addon.manifestUrl,
                    name = addon.userSetName?.takeIf { it.isNotBlank() } ?: addon.manifest?.name ?: "",
                    enabled = addon.enabled,
                    sortOrder = index,
                )
            }
        pushJobsByProfile[profileId]?.cancel()
        var pushJob: Job? = null
        pushJob = scope.launch {
            try {
                delay(ADDON_PUSH_DEBOUNCE_MS)
                accountListMutex.withLock { sendToAccount(profileId, userId, localAddons, accountRead) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log.e(error) { "pushToServer() — FAILED" }
                InAppLogger.error("Addons/Repository", "pushToServer failed: ${InAppLogger.throwableSummary(error)}")
            } finally {
                if (pushJobsByProfile[profileId] === pushJob) {
                    pushJobsByProfile.remove(profileId)
                }
            }
        }
        pushJobsByProfile[profileId] = pushJob
    }

    /** Throws when the account can't be read or written now; the changes then stay for a later try. */
    private suspend fun sendToAccount(
        profileId: Int,
        userId: String,
        localAddons: List<AddonPushItem>,
        accountRead: Boolean,
    ) {
        val wholeList = profileId in wholeListProfiles.value
        val edits = pendingEdits.of(profileId, userId)
        if (!wholeList && edits.isEmpty()) return
        val addons = if (wholeList && accountRead) {
            localAddons
        } else {
            val account = fetchAccountRows(profileId).map(::toPushItem).distinctBy { it.url }
            when {
                account.isEmpty() -> localAddons
                // A list that was never read from the account here: its add-ons stay, this phone's come after them.
                !accountRead -> accountAddonsFirst(account, localAddons, ShontiBuildService.appliedAddonUrls) { it.url }
                    .withEdits(edits)
                else -> account.withEdits(edits)
            }
        }
        if (signedInUserId() != userId || !shouldPushAddonsToServer(AuthRepository.state.value)) {
            log.d { "pushToServer() — cancelled: registered authenticated session no longer active" }
            return
        }
        log.d { "pushToServer() — profileId=$profileId, pushing ${addons.size} addons" }
        InAppLogger.debug("Addons/Repository", "pushToServer profile=$profileId count=${addons.size} edits=${edits.size}")
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            put("p_addons", json.encodeToJsonElement(addons))
            putSyncOriginClientId()
        }
        SupabaseProvider.client.postgrest.rpc("sync_push_addons", params)
        pendingEdits.sent(profileId, userId, edits.size)
        wholeListProfiles.update { it - profileId }
        log.d { "pushToServer() — success" }
        InAppLogger.info("Addons/Repository", "pushToServer success count=${addons.size}")
        // From here on this phone holds the account's list, with what other devices changed.
        if (signedInUserId() != userId || currentProfileId != profileId) return
        if (addons == localAddons) {
            markAccountListRead(profileId, userId)
        } else if (accountRead) {
            applyAccountList(addons.withEdits(pendingEdits.of(profileId, userId)))
        }
    }

    private fun markRefreshing(manifestUrl: String, job: Job) {
        _uiState.update { current ->
            if (!activeRefreshJobs.isCurrent(manifestUrl, job)) return@update current
            current.copy(
                addons = current.addons.map { addon ->
                    if (addon.manifestUrl == manifestUrl) {
                        addon.copy(
                            isRefreshing = true,
                            errorMessage = null,
                        )
                    } else {
                        addon
                    }
                },
            )
        }
    }

    private fun persist() {
        val addons = _uiState.value.addons
        AddonStorage.saveInstalledAddonUrls(
            currentProfileId,
            dedupeManifestUrls(addons.map { it.manifestUrl }),
        )
        AddonStorage.saveAddonEnabledStates(
            currentProfileId,
            addons.associate { it.manifestUrl to it.enabled },
        )
    }

    private fun loadLocalEnabledStates(): Map<String, Boolean> =
        AddonStorage.loadAddonEnabledStates(currentProfileId)
            .mapKeys { (url, _) -> ensureManifestSuffix(url) }

    private fun resolveEffectiveProfileId(profileId: Int): Int {
        val active = ProfileRepository.state.value.activeProfile
        return if (active != null && active.profileIndex != 1 && active.usesPrimaryAddons) 1 else profileId
    }

    private fun isUsingPrimaryAddonsFromSecondaryProfile(): Boolean {
        val active = ProfileRepository.state.value.activeProfile
        return active != null && active.profileIndex != 1 && active.usesPrimaryAddons
    }
}

internal class AddonRefreshJobs {
    private val active = MutableStateFlow<Map<String, Job>>(emptyMap())

    fun start(manifestUrl: String, job: Job) {
        val previous = active.getAndUpdate { jobs ->
            if (manifestUrl in jobs) jobs else jobs + (manifestUrl to job)
        }
        if (manifestUrl in previous) {
            job.cancel()
            return
        }

        job.invokeOnCompletion {
            active.update { jobs -> if (jobs[manifestUrl] === job) jobs - manifestUrl else jobs }
        }
        job.start()
    }

    fun isCurrent(manifestUrl: String, job: Job): Boolean = active.value[manifestUrl] === job

    fun cancelAll() {
        val previous = active.getAndUpdate { emptyMap() }
        previous.values.forEach(Job::cancel)
    }
}

private fun ManagedAddon?.toPendingAddon(
    manifestUrl: String,
    userSetName: String? = null,
    enabled: Boolean? = null,
): ManagedAddon =
    when {
        this == null -> ManagedAddon(
            manifestUrl = manifestUrl,
            isRefreshing = enabled ?: true,
            userSetName = userSetName,
            enabled = enabled ?: true,
        )
        manifest != null -> copy(
            manifestUrl = manifestUrl,
            isRefreshing = false,
            userSetName = userSetName ?: this.userSetName,
            enabled = enabled ?: this.enabled,
        )
        isRefreshing -> copy(
            manifestUrl = manifestUrl,
            userSetName = userSetName ?: this.userSetName,
            enabled = enabled ?: this.enabled,
        )
        else -> copy(
            manifestUrl = manifestUrl,
            isRefreshing = enabled ?: this.enabled,
            errorMessage = null,
            userSetName = userSetName ?: this.userSetName,
            enabled = enabled ?: this.enabled,
        )
    }

private fun dedupeManifestUrls(urls: List<String>): List<String> =
    urls.map(::ensureManifestSuffix).distinct()

private fun ensureManifestSuffix(url: String): String {
    val path = url.substringBefore("?").trimEnd('/')
    val query = url.substringAfter("?", "")
    val withSuffix = if (path.endsWith("/manifest.json")) path else "$path/manifest.json"
    return if (query.isEmpty()) withSuffix else "$withSuffix?$query"
}

private fun normalizeManifestUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    require(trimmed.isNotEmpty()) { runBlocking { getString(Res.string.addons_error_enter_url) } }

    val normalizedScheme = when {
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        trimmed.startsWith("stremio://") -> "https://${trimmed.removePrefix("stremio://")}"
        else -> "https://$trimmed"
    }

    val withoutFragment = normalizedScheme.substringBefore("#")
    val query = withoutFragment.substringAfter("?", "")
    val path = withoutFragment.substringBefore("?").trimEnd('/')
    val manifestPath = if (path.endsWith("/manifest.json")) {
        path
    } else {
        "$path/manifest.json"
    }

    return if (query.isEmpty()) manifestPath else "$manifestPath?$query"
}
