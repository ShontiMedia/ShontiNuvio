package com.nuvio.app.features.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Songs like the one playing: Deezer's artist radio (the artist and similar ones), the catalogue Shonti Music is made
 * of. Asked straight from the device, with no key and no sign-in. The songs are Shonti Music's own, so they play, get
 * liked and join playlists like any other.
 */
internal object MusicRadio {
    private const val DEEZER = "https://api.deezer.com"
    private const val KEY_AUTO = "music_radio_auto"
    private const val ASK_FOR = 50
    private const val SONGS = 25
    /** The radio of an artist with a big catalogue can be mostly their own songs. */
    private const val PER_ARTIST = 5
    /** An artist without a radio: the ones before them in the queue are tried, up to this many artists in all. */
    private const val ARTISTS_TRIED = 4

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val autoFlow by lazy { MutableStateFlow(MusicPlatform.readSetting(KEY_AUTO) != "off") }

    /** When the queue ends, similar songs go on playing by themselves. */
    val auto: StateFlow<Boolean> get() = autoFlow

    fun setAuto(on: Boolean) {
        MusicPlatform.writeSetting(KEY_AUTO, if (on) "on" else "off")
        autoFlow.value = on
    }

    /**
     * Songs to play after [queue], like the first of [seeds] whose artist has a radio. Empty: none of them has one.
     * Throws when Deezer couldn't be asked.
     */
    suspend fun songsLike(seeds: List<MusicTrack>, queue: List<MusicTrack>): List<MusicTrack> {
        for (seed in seeds.distinctBy { MusicSongMatch.artistWords(it.artist) }.take(ARTISTS_TRIED)) {
            val artist = artistId(seed) ?: continue
            val songs = pick(ask("/artist/$artist/radio?limit=$ASK_FOR").mapNotNull(::track), queue)
            if (songs.isNotEmpty()) return songs
        }
        return emptyList()
    }

    /** What is new in [found]: a song that is in the queue already stays out, also under another id or as another upload. */
    fun pick(found: List<MusicTrack>, queue: List<MusicTrack>): List<MusicTrack> {
        val heard = queue.mapTo(mutableSetOf(), ::song)
        val byArtist = mutableMapOf<List<String>, Int>()
        return found.filter { track ->
            val artist = MusicSongMatch.artistWords(track.artist)
            val count = byArtist[artist] ?: 0
            (count < PER_ARTIST && heard.add(song(track))).also { if (it) byArtist[artist] = count + 1 }
        }.take(SONGS)
    }

    private fun song(track: MusicTrack) = MusicSongMatch.artistWords(track.artist) to MusicSongMatch.titleWords(track.title)

    private suspend fun artistId(track: MusicTrack): Long? {
        if (track.addonBase == MusicLibrary.SHONTI_MUSIC_URL) {
            track.artistId?.removePrefix(ARTIST_ID)?.toLongOrNull()?.let { return it }
        }
        // A song from the debrid cloud, a YouTube playlist or another add-on only has the artist's name.
        val name = MusicSongMatch.artistWords(track.artist)
        if (name.isEmpty()) return null
        return chooseArtist(name, ask("/search/artist?limit=5&q=${MusicPlatform.encode(name.joinToString(" "))}"))
    }

    /** Deezer finds an Israeli artist by the Hebrew name but answers in Latin letters: there, its first answer counts. */
    fun chooseArtist(name: List<String>, found: List<JsonObject>): Long? {
        val same = found.firstOrNull { MusicSongMatch.artistWords(it.text("name").orEmpty()) == name }
        val chosen = same ?: found.firstOrNull()?.takeIf { name.any(MusicSongMatch::hasHebrew) }
        return chosen?.number("id")
    }

    fun parse(body: String): List<JsonObject> {
        val answer = json.parseToJsonElement(body) as? JsonObject ?: throw MusicAddonException("Bad answer from Deezer")
        // Over its limit it answers 200 with an error inside.
        if ("error" in answer) throw MusicAddonException("Deezer: ${answer["error"]}")
        return (answer["data"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    }

    private suspend fun ask(path: String): List<JsonObject> {
        val (status, body) = MusicPlatform.get(DEEZER + path)
        if (status !in 200..299) throw MusicAddonException("Deezer $status")
        return parse(body)
    }

    /** The song as Shonti Music names it (ids `dzt…`, `dzr…`, `dza…`). */
    fun track(o: JsonObject): MusicTrack? {
        val artist = o["artist"] as? JsonObject
        val album = o["album"] as? JsonObject
        return MusicTrack(
            id = "dzt" + (o.number("id") ?: return null),
            addonBase = MusicLibrary.SHONTI_MUSIC_URL,
            title = o.text("title") ?: return null,
            artist = artist?.text("name").orEmpty(),
            album = album?.text("title"),
            albumId = album?.number("id")?.let { "dza$it" },
            artistId = artist?.number("id")?.let { ARTIST_ID + it },
            durationSec = (o["duration"] as? JsonPrimitive)?.intOrNull ?: 0,
            artworkUrl = album?.let { it.text("cover_xl") ?: it.text("cover_big") ?: it.text("cover_medium") },
        )
    }

    private const val ARTIST_ID = "dzr"

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
}
