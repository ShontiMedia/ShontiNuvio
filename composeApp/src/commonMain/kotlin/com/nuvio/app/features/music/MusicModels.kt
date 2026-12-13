package com.nuvio.app.features.music

import kotlinx.serialization.Serializable

/**
 * ShontiNuvio music screen: music add-ons in the Eclipse format (eclipsemusic.app/docs), the same protocol
 * ARVIO's music tab reads. An add-on is a small web server: `manifest.json`, `search?q=`, `stream/{id}`
 * and the optional `album/{id}`, `artist/{id}`, `playlist/{id}`, `catalog/{id}`.
 * Our own "Shonti Music" (shonti-nuvio.dev/api/public/music) comes preinstalled; users can add any other.
 */
@Serializable
data class MusicAddon(
    val baseUrl: String,
    val id: String,
    val name: String,
    val icon: String? = null,
    val catalogs: List<MusicCatalog> = emptyList(),
    val canSearch: Boolean = true,
    /** Ours: can't be removed, only switched off. */
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
)

@Serializable
data class MusicCatalog(val id: String, val name: String, val type: String = "album")

@Serializable
data class MusicTrack(
    val id: String,
    val addonBase: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val albumId: String? = null,
    val artistId: String? = null,
    val durationSec: Int = 0,
    val artworkUrl: String? = null,
    /** Set when the add-on already gave a playable link with the track (no `stream/{id}` call needed). */
    val streamUrl: String? = null,
)

/** An album or a playlist; both open as a list of songs. */
@Serializable
data class MusicAlbum(
    val id: String,
    val addonBase: String,
    val title: String,
    val artist: String = "",
    val artworkUrl: String? = null,
    val trackCount: Int? = null,
    val year: String? = null,
    val isPlaylist: Boolean = false,
)

/** A playlist the viewer made on this device (name + songs, in their order). */
@Serializable
data class MusicUserPlaylist(
    val id: String,
    val name: String,
    val tracks: List<MusicTrack> = emptyList(),
)

@Serializable
data class MusicArtist(
    val id: String,
    val addonBase: String,
    val name: String,
    val artworkUrl: String? = null,
)

data class MusicSearchResult(
    val tracks: List<MusicTrack> = emptyList(),
    val albums: List<MusicAlbum> = emptyList(),
    val artists: List<MusicArtist> = emptyList(),
    val playlists: List<MusicAlbum> = emptyList(),
) {
    val isEmpty: Boolean get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()

    operator fun plus(other: MusicSearchResult) = MusicSearchResult(
        tracks = tracks + other.tracks,
        albums = albums + other.albums,
        artists = artists + other.artists,
        playlists = playlists + other.playlists,
    )
}

/** One home row: songs (a chart), or album / playlist cards. */
data class MusicShelf(
    val key: String,
    val title: String,
    val tracks: List<MusicTrack> = emptyList(),
    val albums: List<MusicAlbum> = emptyList(),
)

data class MusicArtistPage(
    val artist: MusicArtist,
    val topTracks: List<MusicTrack>,
    val albums: List<MusicAlbum>,
)

class MusicAddonException(message: String) : Exception(message)
