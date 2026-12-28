package com.nuvio.app.shonti

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpPostJson
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.plugins.PluginRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * ShontiNuvio: the build the app starts with when no Nuvio account is signed in (guest).
 *
 * The add-ons, folders and plugin repositories come from shonti-nuvio.dev (/api/public/app/build), the same
 * ones the TV app and a free install from the site get, so they change without an app release.
 * OWNER RULE: a signed-in Nuvio account always wins; this service then does nothing and the account sync rules.
 * One exception (owner, 2026-12-01): a signed-in account that is EMPTY (no add-ons besides Nuvio's stock ones)
 * gets the build like a guest, and the app's own sync pushes it up. From then on that account counts as built here,
 * so "refresh" keeps updating our add-ons there (and only ours).
 * Only the add-ons this service wrote itself are ever replaced; anything the viewer added stays.
 */
object ShontiBuildService {
    private val log = Logger.withTag("ShontiBuild")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val geminiMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val stringList = ListSerializer(String.serializer())
    private val folderOrders = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
    private var started = false

    private val _status = MutableStateFlow<String?>(null)
    /** "ok:<track>:<count>", "account", or "error:<why>" for the status row on the Shonti page. */
    val status: StateFlow<String?> = _status.asStateFlow()

    /** Called once the app runtime is up (after the gate). */
    @OptIn(FlowPreview::class)
    fun start() {
        if (started) return
        started = true
        _status.value = ShontiStorage.getString(KEY_STATUS)
        // Live TV: our channels playlist (Israeli channels, sports) is there out of the box, like in the TV app,
        // so the Live TV tab shows. Only a viewer who removed it in Live TV settings keeps it removed; if it went
        // missing any other way (an account or settings import without it, 2026-12-13 iPhone), it comes back.
        if (ShontiStorage.getString(KEY_LIVE_TV_REMOVED_BY_USER) == null) {
            scope.launch(Dispatchers.Main) {
                runCatching {
                    val repo = com.nuvio.app.features.livetv.LiveTvRepository
                    repo.ensureLoaded()
                    val present = repo.uiState.value.playlists.any { it.source.equals(SHONTI_PLAYLIST_URL, ignoreCase = true) }
                    if (!present) repo.addPlaylistUrl(heEn("שונטי", "Shonti"), SHONTI_PLAYLIST_URL)
                    ShontiStorage.putString(KEY_LIVE_TV_ADDED, "1")
                }.onFailure { log.w(it) { "adding the Shonti Live TV playlist failed" } }
            }
        }
        scope.launch {
            AuthRepository.state
                .map { state -> if (state.isBuiltInBuildState()) "guest" else (state as? AuthState.Authenticated)?.userId }
                .distinctUntilChanged()
                .collect { key ->
                    if (key == null) return@collect
                    // A signed-in account: let its startup pull finish, then an empty one gets the build.
                    delay(if (key == "guest") SETTLE_MS else SIGN_IN_SETTLE_MS)
                    for (wait in RETRY_DELAYS_MS) {
                        if (wait > 0) delay(wait)
                        val ok = runCatching { applyIfGuest() }
                            .onFailure { setStatus("error:${it::class.simpleName}: ${it.message}") }
                            .getOrDefault(false)
                        if (ok || _status.value == "account") break
                    }
                    runCatching { followAppLanguage() }
                    runCatching { checkExtraDebrid() }.onFailure { log.w(it) { "extra debrid check failed" } }
                }
        }
        scope.launch {
            delay(SETTLE_MS)
            sendGeminiUnlinks()
            runCatching { forgetDeletedGemini() }.onFailure { log.w(it) { "gemini check failed" } }
        }
        // Safety net: when all of our add-ons vanish (a profile reset), apply again.
        scope.launch {
            AddonRepository.uiState
                .map { state -> state.addons.map { it.manifestUrl } }
                .distinctUntilChanged()
                .debounce(WIPE_DEBOUNCE_MS)
                .collect { urls ->
                    val ours = readList(KEY_APPLIED)
                    // Guest only: in an account, our add-ons vanishing means someone changed the account on purpose.
                    if (ours.isEmpty() || !AuthRepository.state.value.isBuiltInBuildState()) return@collect
                    if (ours.any { it in urls }) return@collect
                    log.i { "built-in add-ons gone, re-applying" }
                    runCatching { applyIfGuest(force = true) }
                }
        }
    }

    /** Guest (no Nuvio account): no session, or the "continue without account" anonymous one. */
    private fun AuthState.isBuiltInBuildState(): Boolean = when (this) {
        AuthState.Loading -> false
        AuthState.Unauthenticated -> true
        is AuthState.Authenticated -> isAnonymous
    }

    /** Guest, or a signed-in account that was empty when we first put the build into it. */
    fun isBuiltInBuildActive(): Boolean {
        val state = AuthRepository.state.value
        if (state.isBuiltInBuildState()) return true
        val userId = (state as? AuthState.Authenticated)?.userId ?: return false
        return ShontiStorage.getString(KEY_ACCOUNT_USER) == userId
    }

    /**
     * A signed-in account takes the build when we already put it there, or when it is empty: none of its add-ons
     * (in the account, and locally) is anything but what the build itself wrote or what Nuvio puts into every new
     * account ([NuvioStartingAddons]). Accounts with their own are never touched.
     */
    private suspend fun accountTakesBuild(): Boolean {
        val userId = (AuthRepository.state.value as? AuthState.Authenticated)?.userId ?: return false
        if (ShontiStorage.getString(KEY_ACCOUNT_USER) == userId) return true
        val ours = readList(KEY_APPLIED)
        AddonRepository.initialize()
        val remote = AddonRepository.shontiRemoteAddonUrls().mapNotNull { AddonRepository.shontiNormalize(it) }
        val local = AddonRepository.uiState.value.addons.map { it.manifestUrl }
        if (!NuvioStartingAddons.nothingElse(remote + local, ours)) return false
        AddonRepository.shontiAccountIsOurs()
        return true
    }

    /** The add-ons the build put on this phone. */
    val appliedAddonUrls: List<String> get() = readList(KEY_APPLIED)

    /**
     * The add-ons the build's own folders were made for, or nothing for a folder the build did not write. Folders
     * written before the list of ours was kept are unknown, so they are looked up too.
     */
    fun addonUrlsForFolders(collectionId: String): List<String> {
        val known = ShontiStorage.getString(KEY_COLLECTION_IDS) != null
        return if (!known || collectionId in readList(KEY_COLLECTION_IDS)) readList(KEY_APPLIED) else emptyList()
    }

    // ---- settings the Shonti page changes ----

    /** Debrid add-on manifest from the pairing, or null on the free track. */
    val debridManifestUrl: String? get() = ShontiStorage.getString(KEY_DEBRID)?.takeIf { it.isNotBlank() }

    suspend fun setDebridManifestUrl(url: String?): Boolean {
        ShontiStorage.putString(KEY_DEBRID, url?.takeIf { it.isNotBlank() })
        if (url.isNullOrBlank()) ShontiAccountInstaller.forget(ShontiAccountInstaller.Slot.DEBRID)
        connectionsTick.value += 1
        return reapply()
    }

    private val connectionsTick = MutableStateFlow(0)

    /** Ticks when the debrid link or the Gemini token changes (the connections backup follows it). */
    val connectionsChanged: StateFlow<Int> = connectionsTick.asStateFlow()

    /**
     * Fills an empty debrid link / Gemini token from the account backup. Applies nothing: the account already has the
     * add-ons; the values only make the Shonti page and the next update know them again.
     */
    fun restoreConnections(debridManifestUrl: String?, subsToken: String?): Boolean {
        var changed = false
        if (this.debridManifestUrl == null && !debridManifestUrl.isNullOrBlank()) {
            ShontiStorage.putString(KEY_DEBRID, debridManifestUrl)
            changed = true
        }
        if (this.subsToken == null && !subsToken.isNullOrBlank()) {
            ShontiStorage.putString(KEY_SUBS_TOKEN, subsToken)
            changed = true
        }
        if (changed) connectionsTick.value += 1
        return changed
    }

    /** Token of the viewer's Gemini key (our AI subtitles on their own key), or null. */
    val subsToken: String? get() = ShontiStorage.getString(KEY_SUBS_TOKEN)?.takeIf { it.isNotBlank() }

    suspend fun setSubsToken(token: String?): Boolean {
        val old = subsToken
        if (old != null && old != token) {
            // The site holds the key itself: it is deleted there too, now or at the next start with a network.
            writeList(KEY_GEMINI_UNLINK, readList(KEY_GEMINI_UNLINK) + old)
            writeList(KEY_GEMINI_GONE, readList(KEY_GEMINI_GONE) + old)
        }
        ShontiStorage.putString(KEY_SUBS_TOKEN, token?.takeIf { it.isNotBlank() })
        if (token.isNullOrBlank()) ShontiAccountInstaller.forget(ShontiAccountInstaller.Slot.GEMINI)
        connectionsTick.value += 1
        scope.launch { sendGeminiUnlinks() }
        return reapply()
    }

    /** Gemini tokens whose key was deleted: old copies of them in a backup are ignored. */
    fun isGeminiGone(token: String): Boolean = token in readList(KEY_GEMINI_GONE)

    private fun writeList(key: String, values: List<String>) =
        ShontiStorage.putString(key, json.encodeToString(stringList, values.distinct()))

    /** Deletes disconnected Gemini keys from the site; what fails is tried again at the next start. */
    private suspend fun sendGeminiUnlinks() = geminiMutex.withLock {
        for (token in readList(KEY_GEMINI_UNLINK)) {
            val reply = runCatching { postGemini("unlink", token, keep = subsToken) }
                .onFailure { log.w(it) { "gemini unlink" } }.getOrNull()
            if (reply?.ok == true) writeList(KEY_GEMINI_UNLINK, readList(KEY_GEMINI_UNLINK) - token)
        }
    }

    /**
     * Clears the Gemini token when its key was deleted on the site (disconnected on another device). It doesn't count
     * as a disconnect made on this phone: a key linked later on another device may still arrive. Nothing is applied;
     * the site already treats the old token as "no key".
     */
    private suspend fun forgetDeletedGemini() {
        val token = subsToken ?: return
        if (postGemini("status", token).linked != false || subsToken != token) return
        writeList(KEY_GEMINI_GONE, readList(KEY_GEMINI_GONE) + token)
        ShontiStorage.putString(KEY_SUBS_TOKEN, null)
        connectionsTick.value += 1
    }

    private suspend fun postGemini(op: String, token: String, keep: String? = null): GeminiReply {
        val body = buildJsonObject {
            put("op", op)
            put("token", token)
            keep?.let { put("keep", it) }
        }.toString()
        return json.decodeFromString(GeminiReply.serializer(), httpPostJson(GEMINI_URL, body))
    }

    /**
     * Titles and descriptions in Hebrew ("he") or English ("en"). Until the viewer picks on the Shonti page, it
     * follows the app language (English mode, 2026-12-13).
     */
    val metaLanguage: String
        get() = when (ShontiStorage.getString(KEY_META_LANG)) {
            "en" -> "en"
            "he" -> "he"
            else -> if (ShontiLang.isHebrew) "he" else "en"
        }

    /** A build loaded in one app language is reloaded once after the app switches language (only if never picked). */
    private suspend fun followAppLanguage() {
        if (ShontiStorage.getString(KEY_META_LANG) != null) return
        if (_status.value?.startsWith("ok:") != true) return
        val lang = metaLanguage
        if ((ShontiStorage.getString(KEY_APPLIED_UI_LANG) ?: "he") == lang) return
        if (reapply()) ShontiStorage.putString(KEY_APPLIED_UI_LANG, lang)
    }

    suspend fun setMetaLanguage(lang: String): Boolean {
        ShontiStorage.putString(KEY_META_LANG, if (lang == "en") "en" else "he")
        return reapply()
    }

    /** Anime catalogs on (default) or off. */
    val animeEnabled: Boolean get() = ShontiStorage.getString(KEY_ANIME) != "0"

    suspend fun setAnimeEnabled(enabled: Boolean): Boolean {
        ShontiStorage.putString(KEY_ANIME, if (enabled) "1" else "0")
        return reapply()
    }

    /**
     * Guest or a built account: apply the build again. An account with add-ons of its own (owner 2026-12-12, like the
     * TV's "update Shonti" from 2026-12-08): the Shonti page settings still work there; only the account's add-ons
     * that are ours are replaced by the build with the new settings, everything else in the account stays.
     */
    suspend fun reapply(): Boolean = runCatching {
        if (isBuiltInBuildActive()) applyIfGuest(force = true) else updateAccount()
    }.getOrElse {
        setStatus("error:${it::class.simpleName}: ${it.message}")
        false
    }

    private suspend fun updateAccount(): Boolean = mutex.withLock {
        if (AuthRepository.state.value !is AuthState.Authenticated) return@withLock false
        val build = fetchBuild() ?: return@withLock false
        val wanted = build.addons.mapNotNull { AddonRepository.shontiNormalize(it.url) }.distinct()
        if (wanted.isEmpty()) {
            setStatus("error:empty build")
            return@withLock false
        }
        AddonRepository.initialize()
        val addons = AddonRepository.uiState.value.addons
        // The account's own AIOStreams instance (not one of the build's, not this phone's debrid) is theirs to keep,
        // and so is the Shonti TV add-on (users of the site build keep their IPTV, owner 2026-12-11).
        val keepIds = (wanted + listOfNotNull(debridManifestUrl)).mapNotNull(::instanceId).toSet()
        val replace = addons.filter { a ->
            val url = a.manifestUrl
            isOurs(url) && !isShontiTv(url, a.manifest?.name ?: a.userSetName) &&
                (instanceId(url)?.let { it in keepIds } ?: true)
        }.map { it.manifestUrl }.toSet() + readList(KEY_APPLIED)
        val kept = addons.map { it.manifestUrl }.filter { it !in replace && it !in wanted }
        // First with the list as it was: a linked debrid that went missing and comes back now is a new choice.
        switchOffExtraDebrid()
        AddonRepository.shontiSetAddons(wanted + kept)
        switchOffExtraDebrid()
        runCatching { applyCollections(build.collectionsUrl) }.onFailure { log.w(it) { "collections" } }
        runCatching { hideFolderCatalogsFromHome(wanted) }.onFailure { log.w(it) { "home rows" } }
        // Remember what we wrote so the next change replaces it, but the account is not marked as built.
        ShontiStorage.putString(KEY_APPLIED, json.encodeToString(stringList, wanted))
        AddonRepository.shontiPushNow()
        setStatus("account")
        true
    }

    /**
     * Switches off a second "Shonti Debrid" (a site install, or a link made on another device) next to the one linked on
     * this phone, and puts it last ([ShontiDebridDuplicates]). The repository pushes the change to a signed-in account.
     */
    private fun switchOffExtraDebrid() {
        val linked = debridManifestUrl ?: return
        val installed = AddonRepository.uiState.value.addons.associateBy { it.manifestUrl }
        val urls = installed.keys.toList()
        val plan = ShontiDebridDuplicates.plan(
            urls, linked, readList(KEY_EXTRA_DEBRID).toSet(), { installed[it]?.enabled ?: true },
        ) { installed[it]?.manifest?.name }
        plan.on.forEach { AddonRepository.setAddonEnabled(it, true) }
        plan.off.forEach { AddonRepository.setAddonEnabled(it, false) }
        if (plan.off.isNotEmpty()) AddonRepository.shontiSetAddons(urls - plan.off + plan.off)
        ShontiStorage.putString(KEY_EXTRA_DEBRID, json.encodeToString(stringList, plan.handled.toList()))
    }

    /** The same at start, in the account too (owner 2026-12-24): no press needed. */
    private suspend fun checkExtraDebrid() = mutex.withLock {
        AddonRepository.initialize()
        switchOffExtraDebrid()
    }

    /** Hosted on our site. */
    private fun isOurs(url: String): Boolean {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
        return host == SITE_HOST || host.endsWith(".$SITE_HOST")
    }

    /** The Shonti TV add-on (live channels), which stays in an account. */
    private fun isShontiTv(url: String, name: String?): Boolean =
        (url.contains("/shonti-tv", true) && !url.contains("/shonti-tv/sports", true)) ||
            (name != null && SHONTI_TV_NAME.containsMatchIn(name))

    /** The instance id in an AIOStreams address (".../stremio/<uuid>/..."), or null for anything else. */
    private fun instanceId(url: String): String? =
        if (!url.contains("/aiostreams/", true)) null
        else AIOSTREAMS_INSTANCE.find(url)?.groupValues?.get(1)?.lowercase()

    // ---- pairing (debrid key / Gemini key entered on our site page) ----

    data class Pairing(val code: String, val secret: String, val url: String, val expiresInSeconds: Int)

    sealed class PairingResult {
        data object Pending : PairingResult()
        data object Expired : PairingResult()
        data class Ready(val manifestUrl: String) : PairingResult()
        data class SubsReady(val token: String) : PairingResult()
    }

    suspend fun startPairing(gemini: Boolean = false): Pairing? = runCatching {
        val body = httpPostJson(PAIR_URL, if (gemini) "{\"kind\":\"gemini\"}" else "{}")
        val dto = json.decodeFromString(PairDto.serializer(), body)
        if (dto.code.isBlank() || dto.secret.isBlank() || dto.url.isBlank()) null
        else Pairing(dto.code, dto.secret, dto.url, dto.expiresIn)
    }.onFailure { log.w(it) { "pairing start failed" } }.getOrNull()

    suspend fun pollPairing(pairing: Pairing): PairingResult {
        val body = runCatching { httpGetText("$PAIR_URL?code=${pairing.code}&secret=${pairing.secret}") }.getOrNull()
            ?: return PairingResult.Pending
        val dto = runCatching { json.decodeFromString(PollDto.serializer(), body) }.getOrNull() ?: return PairingResult.Pending
        return when (dto.status) {
            "ready" -> when {
                !dto.subsToken.isNullOrBlank() -> PairingResult.SubsReady(dto.subsToken)
                !dto.manifestUrl.isNullOrBlank() -> PairingResult.Ready(dto.manifestUrl)
                else -> PairingResult.Pending
            }
            "expired" -> PairingResult.Expired
            else -> PairingResult.Pending
        }
    }

    // ---- applying the build ----

    private suspend fun applyIfGuest(force: Boolean = false): Boolean = mutex.withLock {
        val auth = AuthRepository.state.value
        val inAccount = !auth.isBuiltInBuildState()
        val accountUser = (auth as? AuthState.Authenticated)?.userId
        // First time into this account: write everything even if it is already local, so it is pushed up.
        val freshAccount = inAccount && ShontiStorage.getString(KEY_ACCOUNT_USER) != accountUser
        if (inAccount) {
            val takes = runCatching { accountTakesBuild() }
                .onFailure { setStatus("error:${it::class.simpleName}: ${it.message}") }
                .getOrElse { return@withLock false }
            if (!takes) {
                setStatus("account")
                return@withLock false
            }
        }
        val build = fetchBuild() ?: return@withLock false
        val wanted = build.addons.mapNotNull { AddonRepository.shontiNormalize(it.url) }.distinct()
        if (wanted.isEmpty()) {
            setStatus("error:empty build")
            return@withLock false
        }
        val repos = build.pluginRepos.orEmpty().map { it.url.trim() }.filter { it.startsWith("https://") }
        val signature = "${build.version}|${build.track}|${wanted.joinToString(",")}|${repos.joinToString(",")}"

        AddonRepository.initialize()
        val current = AddonRepository.uiState.value.addons.map { it.manifestUrl }
        val stillInstalled = wanted.all { it in current }
        if (!force && !freshAccount && stillInstalled && ShontiStorage.getString(KEY_SIGNATURE) == signature) {
            setStatus("ok:${build.track}:${wanted.size}")
            return@withLock true
        }
        // Only what we wrote before is replaced; the viewer's own add-ons stay after ours.
        val previous = readList(KEY_APPLIED)
        // The first time in an account, Nuvio's own starting add-ons make way for ours. Added again later, they stay.
        val kept = current.filter { it !in previous && it !in wanted && !(freshAccount && NuvioStartingAddons.contains(it)) }
        // First with the list as it was: a linked debrid that went missing and comes back now is a new choice.
        switchOffExtraDebrid()
        AddonRepository.shontiSetAddons(wanted + kept)
        switchOffExtraDebrid()

        runCatching { applyCollections(build.collectionsUrl) }.onFailure { log.w(it) { "collections" } }
        runCatching { applyPluginRepos(repos) }.onFailure { log.w(it) { "plugin repos" } }
        runCatching { hideFolderCatalogsFromHome(wanted) }.onFailure { log.w(it) { "home rows" } }

        ShontiStorage.putString(KEY_APPLIED, json.encodeToString(stringList, wanted))
        ShontiStorage.putString(KEY_SIGNATURE, signature)
        if (inAccount) {
            AddonRepository.shontiPushNow()
            ShontiStorage.putString(KEY_ACCOUNT_USER, accountUser)
        }
        setStatus("ok:${build.track}:${wanted.size}")
        true
    }

    private suspend fun fetchBuild(): BuildDto? {
        val url = buildString {
            append(BUILD_URL).append("?lang=").append(metaLanguage).append("&platform=mobile")
            debridManifestUrl?.let { append("&debrid=").append(encode(it)) }
            subsToken?.let { append("&subs=").append(encode(it)) }
            if (!animeEnabled) append("&anime=0")
        }
        val body = try {
            httpGetText(url)
        } catch (e: Throwable) {
            setStatus("error:${e::class.simpleName}: ${e.message}")
            return null
        }
        return runCatching { json.decodeFromString(BuildDto.serializer(), body) }
            .onFailure { setStatus("error:bad response") }
            .getOrNull()
    }

    /** Our folders arrive as collections; ones with the same id are replaced, others are kept. */
    private suspend fun applyCollections(url: String?) {
        if (url.isNullOrBlank()) return
        val payload = httpGetText(url)
        val imported = json.decodeFromString(ListSerializer(Collection.serializer()), payload)
        if (imported.isEmpty()) return
        CollectionRepository.initialize()
        val current = CollectionRepository.collections.value.toMutableList()
        for (collection in imported) {
            val ordered = withSavedFolderOrder(collection)
            val index = current.indexOfFirst { it.id == collection.id }
            if (index >= 0) current[index] = ordered else current.add(ordered)
        }
        CollectionRepository.setCollections(current)
        writeList(KEY_COLLECTION_IDS, imported.map { it.id })
    }

    private suspend fun applyPluginRepos(wanted: List<String>) {
        val previous = readList(KEY_PLUGIN_REPOS)
        PluginRepository.initialize()
        val installed = PluginRepository.uiState.value.repositories.map { it.manifestUrl }
        fun same(a: String, b: String) = a.trimEnd('/').equals(b.trimEnd('/'), ignoreCase = true)
        for (old in previous.filter { p -> wanted.none { same(it, p) } }) {
            installed.firstOrNull { same(it, old) }?.let { runCatching { PluginRepository.removeRepository(it) } }
        }
        for (url in wanted) {
            if (installed.any { same(it, url) }) continue
            runCatching { PluginRepository.addRepository(url) }
        }
        ShontiStorage.putString(KEY_PLUGIN_REPOS, json.encodeToString(stringList, wanted))
    }

    /**
     * Our Data add-on also lists every folder as a "collection" catalog; those are folders, not extra Home rows
     * (the site install hides them the same way), so they are switched off on Home when the build is applied.
     */
    private suspend fun hideFolderCatalogsFromHome(wanted: List<String>) {
        val loaded = withTimeoutOrNull(30_000L) {
            AddonRepository.uiState.first { state ->
                wanted.all { url -> state.addons.any { it.manifestUrl == url && (it.manifest != null || it.errorMessage != null) } }
            }
        } ?: return
        val keys = loaded.addons.filter { it.manifestUrl in wanted }.flatMap { addon ->
            val manifest = addon.manifest ?: return@flatMap emptyList()
            manifest.catalogs.filter { it.type.equals("collection", ignoreCase = true) }
                .map { "${manifest.id}:${it.type}:${it.id}" }
        }
        keys.forEach { HomeCatalogSettingsRepository.setEnabled(it, false) }
    }

    // ---- folder order kept across build refreshes (long-press "move") ----

    fun saveFolderOrder(collectionId: String, folderIds: List<String>) {
        val saved = savedFolderOrders().toMutableMap()
        saved[collectionId] = folderIds
        ShontiStorage.putString(KEY_FOLDER_ORDER, json.encodeToString(folderOrders, saved))
    }

    private fun savedFolderOrders(): Map<String, List<String>> = runCatching {
        ShontiStorage.getString(KEY_FOLDER_ORDER)?.let { json.decodeFromString(folderOrders, it) }
    }.getOrNull() ?: emptyMap()

    private fun withSavedFolderOrder(collection: Collection): Collection {
        val order = savedFolderOrders()[collection.id] ?: return collection
        val rank = order.withIndex().associate { it.value to it.index }
        val sorted = collection.folders.withIndex()
            .sortedWith(compareBy({ rank[it.value.id] ?: (order.size + it.index) }, { it.index }))
            .map { it.value }
        return collection.copy(folders = sorted)
    }

    // ---- helpers ----

    private fun setStatus(value: String) {
        val v = value.take(300)
        ShontiStorage.putString(KEY_STATUS, v)
        _status.value = v
        log.d { "status $v" }
    }

    private fun readList(key: String): List<String> = runCatching {
        ShontiStorage.getString(key)?.let { json.decodeFromString(stringList, it) }
    }.getOrNull() ?: emptyList()

    private fun encode(value: String): String = buildString {
        for (b in value.encodeToByteArray()) {
            val c = b.toInt().toChar()
            if (c.isLetterOrDigit() && c.code < 128 || c in "-_.~") append(c)
            else append('%').append(((b.toInt() and 0xFF) + 0x100).toString(16).substring(1).uppercase())
        }
    }

    @Serializable
    private data class BuildDto(
        val version: Int = 0,
        val track: String = "free",
        val addons: List<AddonDto> = emptyList(),
        val collectionsUrl: String? = null,
        val pluginRepos: List<PluginRepoDto>? = null,
    )

    @Serializable
    private data class AddonDto(val name: String = "", val url: String = "")

    @Serializable
    private data class PluginRepoDto(val name: String = "", val url: String = "")

    @Serializable
    private data class PairDto(val code: String = "", val secret: String = "", val url: String = "", val expiresIn: Int = 900)

    /** Fields the site did not send stay null: only a clear answer counts. */
    @Serializable
    private data class GeminiReply(val ok: Boolean? = null, val linked: Boolean? = null)

    @Serializable
    private data class PollDto(val status: String = "pending", val manifestUrl: String? = null, val subsToken: String? = null)

    private const val BUILD_URL = "https://shonti-nuvio.dev/api/public/app/build"
    private const val GEMINI_URL = "https://shonti-nuvio.dev/api/public/app/gemini"
    private const val PAIR_URL = "https://shonti-nuvio.dev/api/public/app/pair"
    private const val KEY_LIVE_TV_ADDED = "live_tv_added"
    private const val KEY_LIVE_TV_REMOVED_BY_USER = "live_tv_removed_by_user"
    private const val SHONTI_PLAYLIST_URL = "https://shonti-nuvio.dev/api/public/shonti-tv/playlist.m3u"
    private const val KEY_STATUS = "status"
    private const val KEY_APPLIED = "applied_addon_urls"
    private const val KEY_COLLECTION_IDS = "applied_collection_ids"
    private const val KEY_SIGNATURE = "build_signature"
    private const val KEY_PLUGIN_REPOS = "applied_plugin_repos"
    private const val KEY_DEBRID = "debrid_manifest_url"
    private const val KEY_EXTRA_DEBRID = "extra_debrid_switched_off"
    private const val KEY_SUBS_TOKEN = "subs_token"
    private const val KEY_GEMINI_UNLINK = "gemini_tokens_to_unlink"
    private const val KEY_GEMINI_GONE = "gemini_tokens_gone"
    private const val KEY_META_LANG = "meta_language"
    private const val KEY_APPLIED_UI_LANG = "applied_ui_meta_language"
    private const val KEY_ANIME = "anime_enabled"
    private const val KEY_FOLDER_ORDER = "folder_order"
    private const val SETTLE_MS = 2_000L
    private const val SIGN_IN_SETTLE_MS = 10_000L
    private const val KEY_ACCOUNT_USER = "built_account_user_id"
    private const val WIPE_DEBOUNCE_MS = 4_000L
    private val RETRY_DELAYS_MS = listOf(0L, 5_000L, 15_000L, 45_000L)
    private const val SITE_HOST = "shonti-nuvio.dev"
    private val SHONTI_TV_NAME = Regex("(?i)shonti[ _-]*(live[ _-]*)?tv")
    private val AIOSTREAMS_INSTANCE = Regex("(?i)/stremio/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})")
}
