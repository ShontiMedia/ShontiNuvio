package com.nuvio.tv.shonti.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import com.nuvio.tv.shonti.heEn

/**
 * The music the viewer keeps on this device: their music add-ons (ours first, preinstalled), liked songs and
 * recently played. Kept in the Shonti storage, like the Telegram screen's series.
 */
object MusicLibrary {
    private const val TAG = "MusicLibrary"
    @Volatile private var prefs: SharedPreferences? = null

    /** Called once from the app start, before the music screen is opened. */
    fun initialize(context: Context) {
        if (prefs != null) return
        DebridCloudMusic.initialize(context)
        MusicLyricsClient.initialize(context)
        prefs = context.applicationContext.getSharedPreferences("shonti_music", Context.MODE_PRIVATE)
        addonsFlow.value = loadAddons()
        likedFlow.value = load(KEY_LIKED)
        recentFlow.value = load(KEY_RECENT)
        playlistsFlow.value = loadPlaylists()
    }

    private object ShontiStorage {
        fun getString(key: String): String? = prefs?.getString(key, null)
        fun putString(key: String, value: String) { prefs?.edit()?.putString(key, value)?.apply() }
    }
    private val json = Json { ignoreUnknownKeys = true }

    const val SHONTI_MUSIC_URL = "https://shonti-nuvio.dev/api/public/music"
    private const val KEY_ADDONS = "music_addons"
    private const val KEY_LIKED = "music_liked"
    private const val KEY_RECENT = "music_recent"
    private const val KEY_PLAYLISTS = "music_playlists"
    private const val MAX_RECENT = 60

    /** Shown before the manifest was ever read (first start offline): search and play still work. */
    private val SHONTI_MUSIC_FALLBACK = MusicAddon(
        baseUrl = SHONTI_MUSIC_URL,
        id = "dev.shonti.music",
        name = "Shonti Music",
        catalogs = listOf(
            MusicCatalog("top-il", heEn("המצעד הישראלי", "Israeli chart"), "track"),
            MusicCatalog("top-world", heEn("המצעד העולמי", "World chart"), "track"),
            MusicCatalog("il-playlists", heEn("פלייליסטים ישראליים", "Israeli playlists"), "playlist"),
            MusicCatalog("world-albums", heEn("אלבומים חמים בעולם", "Hot albums worldwide"), "album"),
        ),
        builtIn = true,
    )

    private val addonsFlow = MutableStateFlow(loadAddons())
    val addons: StateFlow<List<MusicAddon>> = addonsFlow.asStateFlow()

    private val likedFlow = MutableStateFlow(load(KEY_LIKED))
    val liked: StateFlow<List<MusicTrack>> = likedFlow.asStateFlow()

    private val recentFlow = MutableStateFlow(load(KEY_RECENT))
    val recent: StateFlow<List<MusicTrack>> = recentFlow.asStateFlow()

    private val playlistsFlow = MutableStateFlow(loadPlaylists())
    val playlists: StateFlow<List<MusicUserPlaylist>> = playlistsFlow.asStateFlow()

    private fun loadPlaylists(): List<MusicUserPlaylist> =
        ShontiStorage.getString(KEY_PLAYLISTS)
            ?.let { runCatching { json.decodeFromString(ListSerializer(MusicUserPlaylist.serializer()), it) }.getOrNull() }
            .orEmpty()

    private fun savePlaylists(list: List<MusicUserPlaylist>) {
        playlistsFlow.value = list
        ShontiStorage.putString(KEY_PLAYLISTS, json.encodeToString(ListSerializer(MusicUserPlaylist.serializer()), list))
    }

    /** A new playlist (newest first), with [first] in it when given. */
    fun createPlaylist(name: String, first: MusicTrack? = null): MusicUserPlaylist {
        val playlist = MusicUserPlaylist(
            id = "pl" + kotlin.random.Random.nextLong().toULong().toString(36),
            name = name.trim().ifBlank { heEn("פלייליסט", "Playlist") },
            tracks = listOfNotNull(first?.copy(streamUrl = null)),
        )
        savePlaylists(listOf(playlist) + playlistsFlow.value)
        return playlist
    }

    /** A new playlist (newest first) holding [tracks], e.g. one imported from YouTube. */
    fun createPlaylistWith(name: String, tracks: List<MusicTrack>): MusicUserPlaylist {
        val playlist = MusicUserPlaylist(
            id = "pl" + kotlin.random.Random.nextLong().toULong().toString(36),
            name = name.trim().ifBlank { heEn("פלייליסט", "Playlist") },
            tracks = tracks.distinctBy { it.id }.map { it.copy(streamUrl = null) },
        )
        savePlaylists(listOf(playlist) + playlistsFlow.value)
        return playlist
    }

    fun renamePlaylist(id: String, name: String) {
        if (name.isBlank()) return
        savePlaylists(playlistsFlow.value.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun deletePlaylist(id: String) = savePlaylists(playlistsFlow.value.filter { it.id != id })

    /** Adds [track] at the end; false when it is already there. */
    fun addToPlaylist(id: String, track: MusicTrack): Boolean {
        val target = playlistsFlow.value.firstOrNull { it.id == id } ?: return false
        if (target.tracks.any { it.sameAs(track) }) return false
        savePlaylists(playlistsFlow.value.map { if (it.id == id) it.copy(tracks = it.tracks + track.copy(streamUrl = null)) else it })
        return true
    }

    fun removeFromPlaylist(id: String, track: MusicTrack) =
        savePlaylists(playlistsFlow.value.map { if (it.id == id) it.copy(tracks = it.tracks.filterNot { t -> t.sameAs(track) }) else it })

    fun playlist(id: String): MusicUserPlaylist? = playlistsFlow.value.firstOrNull { it.id == id }

    private fun loadAddons(): List<MusicAddon> {
        val saved = ShontiStorage.getString(KEY_ADDONS)
            ?.let { runCatching { json.decodeFromString(ListSerializer(MusicAddon.serializer()), it) }.getOrNull() }
            .orEmpty()
        // ours is always there and always first (switching it off is allowed, removing it is not)
        val ours = saved.firstOrNull { it.baseUrl == SHONTI_MUSIC_URL } ?: SHONTI_MUSIC_FALLBACK
        return listOf(ours.copy(builtIn = true)) + saved.filter { it.baseUrl != SHONTI_MUSIC_URL }
    }

    private fun saveAddons(list: List<MusicAddon>) {
        addonsFlow.value = list
        ShontiStorage.putString(KEY_ADDONS, json.encodeToString(ListSerializer(MusicAddon.serializer()), list))
    }

    private fun load(key: String): List<MusicTrack> =
        ShontiStorage.getString(key)
            ?.let { runCatching { json.decodeFromString(ListSerializer(MusicTrack.serializer()), it) }.getOrNull() }
            .orEmpty()

    private fun save(key: String, flow: MutableStateFlow<List<MusicTrack>>, list: List<MusicTrack>) {
        flow.value = list
        ShontiStorage.putString(key, json.encodeToString(ListSerializer(MusicTrack.serializer()), list))
    }

    val enabledAddons: List<MusicAddon> get() = addonsFlow.value.filter { it.enabled }

    /** Re-reads the manifests (catalog names can change on the server); keeps the old entry on failure. */
    suspend fun refreshManifests() {
        val fresh = coroutineScope {
            addonsFlow.value.map { addon ->
                async {
                    withTimeoutOrNull(10_000) {
                        runCatching { EclipseMusicClient.manifest(addon.baseUrl, addon.builtIn) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                    }?.copy(enabled = addon.enabled) ?: addon
                }
            }.awaitAll()
        }
        saveAddons(fresh)
    }

    suspend fun addAddon(url: String): Result<MusicAddon> = runCatching {
        val addon = EclipseMusicClient.manifest(url)
        if (addonsFlow.value.any { it.baseUrl == addon.baseUrl }) throw MusicAddonException("This add-on is already added")
        saveAddons(addonsFlow.value + addon)
        addon
    }.onFailure { Log.w(TAG, "add music add-on failed: ${it.message}") }

    fun removeAddon(addon: MusicAddon) {
        if (addon.builtIn) return
        saveAddons(addonsFlow.value.filter { it.baseUrl != addon.baseUrl })
    }

    fun setEnabled(addon: MusicAddon, enabled: Boolean) {
        saveAddons(addonsFlow.value.map { if (it.baseUrl == addon.baseUrl) it.copy(enabled = enabled) else it })
    }

    fun isLiked(track: MusicTrack): Boolean = likedFlow.value.any { it.sameAs(track) }

    fun toggleLike(track: MusicTrack) {
        val now = likedFlow.value
        save(KEY_LIKED, likedFlow, if (now.any { it.sameAs(track) }) now.filterNot { it.sameAs(track) } else listOf(track.copy(streamUrl = null)) + now)
    }

    fun notePlayed(track: MusicTrack) {
        val list = listOf(track.copy(streamUrl = null)) + recentFlow.value.filterNot { it.sameAs(track) }
        save(KEY_RECENT, recentFlow, list.take(MAX_RECENT))
    }

    fun clearRecent() = save(KEY_RECENT, recentFlow, emptyList())

    /** The home rows of every switched-on add-on, in add-on order; a row that fails is left out. */
    suspend fun shelves(): List<MusicShelf> = coroutineScope {
        // "My cloud music" (songs in the viewer's own debrid) leads when there is any; no key, no shelf.
        val cloud = async {
            withTimeoutOrNull(20_000) {
                runCatching { DebridCloudMusic.shelf() }
                    .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "debrid shelf: ${it.message}") }
                    .getOrNull()
            }
        }
        val rows = enabledAddons.flatMap { addon -> addon.catalogs.map { addon to it } }
            .map { (addon, catalog) ->
                async {
                    // The server answers an occasional 502 while it refreshes a chart: one more try before giving up,
                    // so a single bad answer doesn't end in "could not load music".
                    var shelf: MusicShelf? = null
                    for (attempt in 0 until 2) {
                        if (attempt > 0) kotlinx.coroutines.delay(1_200)
                        shelf = withTimeoutOrNull(15_000) {
                            runCatching { EclipseMusicClient.shelf(addon, catalog) }
                                .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "shelf ${catalog.id}: ${it.message}") }
                                .getOrNull()
                        }
                        if (shelf != null) break
                    }
                    shelf
                }
            }.awaitAll().filterNotNull().filter { it.tracks.isNotEmpty() || it.albums.isNotEmpty() }
        listOfNotNull(cloud.await()) + rows
    }

    /** One search across every switched-on add-on that searches, merged in add-on order. */
    suspend fun search(query: String): MusicSearchResult = coroutineScope {
        val cloud = async {
            withTimeoutOrNull(15_000) {
                runCatching { DebridCloudMusic.search(query) }
                    .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "debrid search: ${it.message}") }
                    .getOrNull()
            } ?: MusicSearchResult()
        }
        val found = enabledAddons.filter { it.canSearch }.map { addon ->
            async {
                withTimeoutOrNull(15_000) {
                    runCatching { EclipseMusicClient.search(addon, query) }
                        .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "search ${addon.name}: ${it.message}") }
                        .getOrNull()
                }
            }
        }.awaitAll().filterNotNull().fold(MusicSearchResult()) { acc, r -> acc + r }
        cloud.await() + found
    }
}

internal fun MusicTrack.sameAs(other: MusicTrack) = id == other.id && addonBase == other.addonBase
