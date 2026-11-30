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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Only the addons this service wrote itself are ever replaced; anything the viewer added stays.
 */
@Singleton
class ShontiBuildService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val collectionsDataStore: CollectionsDataStore,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val mutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    fun start() {
        scope.launch { runCatching { applyIfSignedOut() }.onFailure { Log.w(TAG, "built-in build not applied", it) } }
    }

    /** The debrid manifest the QR pairing stored, or null on the free track. */
    var debridManifestUrl: String?
        get() = prefs.getString(KEY_DEBRID, null)?.takeIf { it.isNotBlank() }
        private set(value) { prefs.edit().putString(KEY_DEBRID, value.orEmpty()).apply() }

    /** Switch tracks (null = back to free) and re-apply right away. */
    suspend fun setDebridManifestUrl(url: String?): Boolean {
        debridManifestUrl = url
        return runCatching { applyIfSignedOut(force = true) }.getOrDefault(false)
    }

    suspend fun applyIfSignedOut(force: Boolean = false): Boolean = mutex.withLock {
        val state = authManager.authState.first { it !is AuthState.Loading }
        if (state !is AuthState.SignedOut) return@withLock false

        val build = fetchBuild() ?: return@withLock false
        val wanted = build.addons.map { canonical(it.url) }.filter { it.isNotBlank() }
        if (wanted.isEmpty()) return@withLock false

        val previous = readList(KEY_APPLIED)
        val signature = "${build.version}|${build.track}|${wanted.joinToString(",")}"
        if (!force && prefs.getString(KEY_SIGNATURE, null) == signature) return@withLock true

        addonPreferences.ensureMigrated()
        val current = addonPreferences.installedAddonUrls.first().map(::canonical)
        // First run: the stock defaults make way for ours. Later: only what we wrote before is replaced.
        val ours = if (previous.isEmpty()) STOCK_DEFAULTS else previous.toSet()
        val kept = current.filter { url -> ours.none { it.equals(url, true) } && wanted.none { it.equals(url, true) } }
        addonPreferences.setAddonOrder(wanted + kept)

        applyCollections(build.collectionsUrl)

        prefs.edit()
            .putString(KEY_APPLIED, gson.toJson(wanted))
            .putString(KEY_SIGNATURE, signature)
            .apply()
        Log.d(TAG, "applied built-in build v${build.version} track=${build.track} addons=${wanted.size}")
        true
    }

    private suspend fun applyCollections(url: String?) {
        if (url.isNullOrBlank()) return
        val json = httpGet(url) ?: return
        val imported = collectionsDataStore.importFromJson(json)
        if (imported.isEmpty()) return
        val current = collectionsDataStore.getCurrentCollections().toMutableList()
        for (collection in imported) {
            val index = current.indexOfFirst { it.id == collection.id }
            if (index >= 0) current[index] = collection else current.add(collection)
        }
        collectionsDataStore.setCollections(current)
    }

    private fun fetchBuild(): BuildDto? {
        val lang = if (LocaleCache.localeTag.startsWith("en", ignoreCase = true)) "en" else "he"
        val debrid = debridManifestUrl
        val url = buildString {
            append(BUILD_URL).append("?lang=").append(lang)
            if (debrid != null) append("&debrid=").append(java.net.URLEncoder.encode(debrid, "UTF-8"))
        }
        val body = httpGet(url) ?: return null
        return runCatching { gson.fromJson(body, BuildDto::class.java) }.getOrNull()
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
        @SerializedName("collectionsUrl") val collectionsUrl: String? = null
    )

    private data class AddonDto(
        @SerializedName("name") val name: String = "",
        @SerializedName("url") val url: String = ""
    )

    private companion object {
        const val TAG = "ShontiBuild"
        const val PREFS = "shonti_build"
        const val KEY_APPLIED = "applied_addon_urls"
        const val KEY_SIGNATURE = "applied_signature"
        const val KEY_DEBRID = "debrid_manifest_url"
        const val MANIFEST = "/manifest.json"
        const val BUILD_URL = "https://shonti-nuvio.dev/api/public/app/build"
        val STOCK_DEFAULTS = setOf("https://v3-cinemeta.strem.io", "https://opensubtitles-v3.strem.io")
    }
}
