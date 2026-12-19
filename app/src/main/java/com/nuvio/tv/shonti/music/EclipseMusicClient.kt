package com.nuvio.tv.shonti.music

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Reads one Eclipse-format music add-on (eclipsemusic.app/docs; written from the public guide, and the same
 * reading ARVIO's EclipseAddonSource does). Every call is a plain GET returning JSON.
 */
object EclipseMusicClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** "…/manifest.json", "stremio://…" or a bare base all become the base without a trailing slash. */
    fun normalizeBase(input: String): String {
        var url = input.trim()
        if (url.startsWith("stremio://", ignoreCase = true)) url = "https://" + url.substring("stremio://".length)
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }
        url = url.substringBefore('?').trimEnd('/')
        if (url.endsWith("/manifest.json", ignoreCase = true)) url = url.dropLast("/manifest.json".length)
        return url.trimEnd('/')
    }

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    private suspend fun httpGetText(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
            if (!r.isSuccessful) throw MusicAddonException("HTTP ${r.code} from $url")
            r.body?.string().orEmpty()
        }
    }

    private fun String.encodeURLParameter(): String = URLEncoder.encode(this, "UTF-8")
    private fun String.encodeURLPathPart(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    private suspend fun get(url: String): JsonObject {
        // ShontiNuvio: Shonti Music in English when the app is; the Hebrew one if the English twin fails.
        val local = com.nuvio.tv.shonti.shontiLocalUrl(url)
        val text = if (local == url) httpGetText(url) else runCatching { httpGetText(local) }.getOrElse { httpGetText(url) }
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        return element as? JsonObject ?: throw MusicAddonException("Bad answer from $url")
    }

    private fun path(base: String, vararg segments: String) =
        base + segments.joinToString("") { "/" + it.encodeURLPathPart() }

    suspend fun manifest(input: String, builtIn: Boolean = false): MusicAddon {
        val base = normalizeBase(input)
        val m = get("$base/manifest.json")
        val resources = m.strings("resources")
        if ("search" !in resources && "stream" !in resources && "catalog" !in resources) {
            throw MusicAddonException("This is not a music add-on")
        }
        val types = m.strings("types")
        if ("movie" in types || "series" in types) throw MusicAddonException("This is a film add-on, not a music one")
        return MusicAddon(
            baseUrl = base,
            id = m.str("id") ?: base,
            name = m.str("name") ?: base.substringAfter("://").substringBefore('/'),
            icon = m.str("icon") ?: m.str("logo"),
            catalogs = m.list("catalogs").mapNotNull { c ->
                val id = c.str("id") ?: return@mapNotNull null
                MusicCatalog(id = id, name = c.str("name") ?: id, type = c.str("type") ?: "album")
            },
            canSearch = "search" in resources,
            builtIn = builtIn,
        )
    }

    suspend fun search(addon: MusicAddon, query: String): MusicSearchResult {
        val body = get("${addon.baseUrl}/search?q=${query.encodeURLParameter()}")
        val base = addon.baseUrl
        return MusicSearchResult(
            tracks = body.list("tracks").mapNotNull { parseTrack(it, base, null) },
            albums = body.list("albums").mapNotNull { parseAlbum(it, base, playlist = false) },
            artists = body.list("artists").mapNotNull { parseArtist(it, base) },
            playlists = body.list("playlists").mapNotNull { parseAlbum(it, base, playlist = true) },
        )
    }

    suspend fun shelf(addon: MusicAddon, catalog: MusicCatalog): MusicShelf {
        val items = get(path(addon.baseUrl, "catalog", catalog.id) + "?skip=0").list("items")
        val base = addon.baseUrl
        val tracks = items.filter { (it.str("type") ?: catalog.type) == "track" }.mapNotNull { parseTrack(it, base, null) }
        val albums = items.mapNotNull { item ->
            when (item.str("type") ?: catalog.type) {
                "album" -> parseAlbum(item, base, playlist = false)
                "playlist" -> parseAlbum(item, base, playlist = true)
                else -> null
            }
        }
        return MusicShelf(key = "${addon.id}/${catalog.id}", title = catalog.name, tracks = tracks, albums = albums)
    }

    suspend fun albumTracks(album: MusicAlbum): List<MusicTrack> {
        if (album.addonBase == DebridCloudMusic.BASE) return DebridCloudMusic.albumTracks(album)
        val body = get(path(album.addonBase, if (album.isPlaylist) "playlist" else "album", album.id))
        val owner = if (album.isPlaylist) null else album
        return body.list("tracks").mapNotNull { parseTrack(it, album.addonBase, owner) }
    }

    suspend fun artist(artist: MusicArtist): MusicArtistPage {
        val body = get(path(artist.addonBase, "artist", artist.id))
        return MusicArtistPage(
            artist = parseArtist(body, artist.addonBase) ?: artist,
            topTracks = body.list("topTracks").mapNotNull { parseTrack(it, artist.addonBase, null) },
            albums = body.list("albums").mapNotNull { parseAlbum(it, artist.addonBase, playlist = false) },
        )
    }

    /**
     * A viewer's own YouTube playlist (public or unlisted link) read by Shonti Music: its name and its songs.
     * The songs (`ytv…`) play their own video through Shonti Music's `stream/`.
     */
    suspend fun importYoutubePlaylist(link: String): Pair<String, List<MusicTrack>> {
        val base = MusicLibrary.SHONTI_MUSIC_URL
        val body = get("$base/import?url=${link.trim().encodeURLParameter()}")
        val tracks = body.list("tracks").mapNotNull { parseTrack(it, base, null) }
        if (tracks.isEmpty()) throw MusicAddonException("Empty playlist")
        return (body.str("title") ?: "YouTube") to tracks
    }

    /** What `stream/{id}` answered: a direct audio link, or a YouTube video whose sound the app pulls itself. */
    data class StreamAnswer(val url: String, val youtubeId: String?)

    suspend fun stream(track: MusicTrack): StreamAnswer {
        track.streamUrl?.let { return StreamAnswer(it, youtubeIdOf(it)) }
        if (track.addonBase == DebridCloudMusic.BASE) return StreamAnswer(DebridCloudMusic.streamUrl(track), null)
        val body = get(path(track.addonBase, "stream", track.id))
        val url = body.str("url") ?: throw MusicAddonException("No source for this song")
        return StreamAnswer(url, body.str("youtubeId") ?: youtubeIdOf(url))
    }

    private val YOUTUBE_ID = Regex("""(?:youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|embed/)|youtu\.be/|music\.youtube\.com/watch\?(?:.*&)?v=)([\w-]{11})""")

    fun youtubeIdOf(url: String): String? = YOUTUBE_ID.find(url)?.groupValues?.get(1)

    // ---- parsing ----

    private fun parseTrack(o: JsonObject, base: String, album: MusicAlbum?): MusicTrack? {
        val id = o.str("id") ?: return null
        val title = o.str("title") ?: o.str("name") ?: return null
        val seconds = o.num("duration")?.toInt() ?: o.num("durationMs")?.let { (it / 1000).toInt() } ?: 0
        return MusicTrack(
            id = id,
            addonBase = base,
            title = title,
            artist = o.str("artist") ?: album?.artist.orEmpty(),
            album = o.str("album") ?: album?.title,
            albumId = o.str("albumId") ?: album?.id,
            artistId = o.str("artistId"),
            durationSec = seconds,
            artworkUrl = o.str("artworkURL") ?: o.str("artworkUrl") ?: album?.artworkUrl,
            streamUrl = o.str("streamURL"),
        )
    }

    private fun parseAlbum(o: JsonObject, base: String, playlist: Boolean): MusicAlbum? {
        val id = o.str("id") ?: return null
        return MusicAlbum(
            id = id,
            addonBase = base,
            title = o.str("title") ?: o.str("name") ?: return null,
            artist = o.str("artist") ?: o.str("creator").orEmpty(),
            artworkUrl = o.str("artworkURL") ?: o.str("artworkUrl"),
            trackCount = o.num("trackCount")?.toInt(),
            year = o.str("year")?.take(4),
            isPlaylist = playlist,
        )
    }

    private fun parseArtist(o: JsonObject, base: String): MusicArtist? {
        val id = o.str("id") ?: return null
        return MusicArtist(
            id = id,
            addonBase = base,
            name = o.str("name") ?: o.str("title") ?: return null,
            artworkUrl = o.str("artworkURL") ?: o.str("artworkUrl"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.let { p -> if (p.isString) p.contentOrNull else p.contentOrNull }?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    private fun JsonObject.list(key: String): List<JsonObject> =
        (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
}
