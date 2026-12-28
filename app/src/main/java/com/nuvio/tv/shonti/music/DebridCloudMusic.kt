package com.nuvio.tv.shonti.music

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.cloud.CloudLibraryFile
import com.nuvio.tv.core.cloud.CloudLibraryItem
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackResult
import com.nuvio.tv.core.cloud.CloudLibraryRepository
import com.nuvio.tv.shonti.heEn
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebridCloudMusicEntryPoint {
    fun cloudLibraryRepository(): CloudLibraryRepository
}

/**
 * "המוזיקה בענן שלי": the songs already in the viewer's own debrid cloud (TorBox / Premiumize, the providers the
 * app's cloud library reads, and Real-Debrid through [RealDebridMusic]), as one shelf on the music screen. Everything
 * runs on the device with the viewer's own link; nothing goes through our server. Each torrent / folder with song files is
 * an album ("Artist - Album (Year) [FLAC]"), its songs play from a fresh debrid link. Covers come from
 * Shonti Music's search (Deezer). No debrid key, no shelf: nothing else on the screen changes.
 */
object DebridCloudMusic {
    private const val TAG = "DebridCloudMusic"
    const val BASE = "shonti-debrid://cloud"
    private const val SHELF_KEY = "debrid/my-cloud"
    private const val CACHE_MS = 5 * 60_000L
    private const val MORE_SOON_MS = 20_000L
    /** How long a song waits for the cloud's list before it goes to YouTube. */
    private const val CLOUD_WAIT_MS = 4_000L
    private val PLAYS_EVERYWHERE = setOf("flac", "mp3", "m4a", "aac", "wav")

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var appContext: Context? = null
    private val mutex = Mutex()
    @Volatile private var cached: List<CloudLibraryItem> = emptyList()
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedSignature = ""
    private val covers = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    private fun repository(): CloudLibraryRepository? = appContext?.let {
        runCatching { EntryPointAccessors.fromApplication(it, DebridCloudMusicEntryPoint::class.java).cloudLibraryRepository() }.getOrNull()
    }

    /** Cloud items that hold at least one song; re-read at most every five minutes (or when [force]). */
    private suspend fun audioItems(force: Boolean = false): List<CloudLibraryItem> = mutex.withLock {
        val now = System.currentTimeMillis()
        val repo = repository() ?: return emptyList()
        val creds = repo.connectedCloudCredentials()
        // another profile or another key: start over
        val realDebrid = RealDebridMusic.accountKey
        val signature = (creds.map { it.provider.id + ":" + it.apiKey.hashCode() } + listOfNotNull(realDebrid)).joinToString(",")
        if (!force && signature == cachedSignature && cachedAt > 0 && now - cachedAt < CACHE_MS) return cached
        if (signature != cachedSignature) cached = emptyList()
        cachedSignature = signature
        if (creds.isEmpty() && realDebrid == null) {
            cached = emptyList(); cachedAt = now
            return emptyList()
        }
        // One service failing leaves the songs it had, and doesn't touch the other's.
        val fromRealDebrid = runCatching { RealDebridMusic.read() }
            .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "Real-Debrid read failed: ${it.message}") }
            .getOrNull()
        val fromCloud = if (creds.isEmpty()) emptyList() else runCatching { repo.refresh() }
            .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "cloud read failed: ${it.message}") }
            .getOrNull()?.items?.filter { item -> item.files.any { it.isAudio } }
        val (hadRealDebrid, hadCloud) = cached.partition { it.providerId == RealDebridMusic.PROVIDER_ID }
        cached = (fromCloud ?: hadCloud) + (fromRealDebrid?.items ?: hadRealDebrid)
        if (fromCloud == null) return cached
        // A big Real-Debrid account is opened a part at a time: go on soon.
        if (fromRealDebrid?.complete == false) {
            cachedAt = now - CACHE_MS + MORE_SOON_MS
            return cached
        }
        cachedAt = now
        cached
    }

    private fun songs(item: CloudLibraryItem): List<CloudLibraryFile> =
        item.files.filter { it.isAudio }.sortedWith(compareBy({ trackNumber(it.name) ?: Int.MAX_VALUE }, { it.name.lowercase() }))

    private fun albumOf(item: CloudLibraryItem): MusicAlbum {
        val parsed = parseAlbumName(item.name)
        return MusicAlbum(
            id = item.stableKey,
            addonBase = BASE,
            title = parsed.album,
            artist = parsed.artist.ifBlank { item.providerName },
            artworkUrl = covers[item.stableKey],
            trackCount = songs(item).size,
            year = parsed.year,
        )
    }

    private fun trackOf(item: CloudLibraryItem, file: CloudLibraryFile, album: MusicAlbum): MusicTrack = MusicTrack(
        id = "${item.stableKey}|${file.stableKey}",
        addonBase = BASE,
        title = cleanSongTitle(file.name, album.artist),
        artist = album.artist,
        album = album.title,
        albumId = album.id,
        artworkUrl = album.artworkUrl,
    )

    /** The home shelf, or null when the viewer has no debrid key or no songs in the cloud. */
    suspend fun shelf(): MusicShelf? {
        val items = audioItems()
        if (items.isEmpty()) return null
        fillCovers(items.take(30))
        return MusicShelf(
            key = SHELF_KEY,
            title = heEn("המוזיקה בענן שלי", "My cloud music"),
            albums = items.map(::albumOf),
        )
    }

    suspend fun albumTracks(album: MusicAlbum): List<MusicTrack> {
        val item = findItem(album.id) ?: return emptyList()
        val full = albumOf(item)
        return songs(item).map { trackOf(item, it, full) }
    }

    /** Songs and albums whose name holds every word of the query (simple, the cloud is small). */
    suspend fun search(query: String): MusicSearchResult {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return MusicSearchResult()
        val items = audioItems()
        if (items.isEmpty()) return MusicSearchResult()
        fun hit(text: String) = text.lowercase().let { t -> words.all { it in t } }
        val albums = items.filter { hit(it.name) }.map(::albumOf)
        val tracks = items.flatMap { item ->
            val album = albumOf(item)
            songs(item).filter { hit(item.name + " " + it.name) }.map { trackOf(item, it, album) }
        }
        return MusicSearchResult(tracks = tracks.take(40), albums = albums)
    }

    /** A fresh playable link for one of our songs (debrid links expire, so never kept in the track). */
    suspend fun streamUrl(track: MusicTrack): String {
        val itemKey = track.id.substringBefore('|')
        val fileKey = track.id.substringAfter('|')
        val item = findItem(itemKey) ?: throw MusicAddonException(heEn("השיר כבר לא נמצא בענן הדבריד", "This song is no longer in your debrid cloud"))
        val file = item.files.firstOrNull { it.stableKey == fileKey }
            ?: throw MusicAddonException(heEn("השיר כבר לא נמצא בענן הדבריד", "This song is no longer in your debrid cloud"))
        val repo = repository() ?: throw MusicAddonException("Debrid unavailable")
        if (item.providerId == RealDebridMusic.PROVIDER_ID) return RealDebridMusic.stream(file)
        return when (val r = repo.resolvePlayback(item, file.copy(playable = true))) {
            is CloudLibraryPlaybackResult.Success -> r.url
            CloudLibraryPlaybackResult.MissingCredentials -> throw MusicAddonException(heEn("אין מפתח דבריד בהגדרות", "No debrid key in Settings"))
            CloudLibraryPlaybackResult.NotPlayable -> throw MusicAddonException("Not playable")
            is CloudLibraryPlaybackResult.Failed -> throw MusicAddonException(r.message ?: "Debrid link failed")
        }
    }

    /**
     * The same song in the viewer's cloud, to play instead of YouTube's; null when it isn't there. Hebrew songs are
     * not looked for: they stay with YouTube (owner 2026-12-27).
     */
    suspend fun findSong(track: MusicTrack): MusicTrack? {
        if (MusicSongMatch.hasHebrew(track.title) || MusicSongMatch.hasHebrew(track.artist)) return null
        // The reading goes on behind a slow answer, so that the next song has it.
        val reading = background.async { audioItems() }
        val items = withTimeoutOrNull(CLOUD_WAIT_MS) { reading.await() } ?: return null
        val (item, file) = items.asSequence()
            .flatMap { item -> songs(item).asSequence().map { item to it } }
            .filter { (item, file) -> file.name.substringAfterLast('.').lowercase() in PLAYS_EVERYWHERE && isSong(track, item, file) }
            .maxByOrNull { (_, file) -> file.sizeBytes ?: 0L } ?: return null
        return trackOf(item, file, albumOf(item))
    }

    private fun isSong(track: MusicTrack, item: CloudLibraryItem, file: CloudLibraryFile): Boolean {
        val name = file.name.substringAfterLast('/')
        return MusicSongMatch.matches(
            title = track.title,
            artist = track.artist,
            album = track.album,
            // "7 rings": the number is the song's, not the track's.
            fileTitles = listOf(cleanSongTitle(name, parseAlbumName(item.name).artist), name.substringBeforeLast('.')),
            fileName = name.substringBeforeLast('.'),
            folder = item.name,
        )
    }

    private suspend fun findItem(key: String): CloudLibraryItem? =
        audioItems().firstOrNull { it.stableKey == key } ?: audioItems(force = true).firstOrNull { it.stableKey == key }

    /** Album covers from Shonti Music's search (Deezer), looked up once per album. */
    private suspend fun fillCovers(items: List<CloudLibraryItem>) {
        val ours = MusicLibrary.addons.value.firstOrNull { it.baseUrl == MusicLibrary.SHONTI_MUSIC_URL } ?: return
        val missing = items.filter { !covers.containsKey(it.stableKey) }
        if (missing.isEmpty()) return
        withTimeoutOrNull(8_000) {
            coroutineScope {
                missing.map { item ->
                    async {
                        val p = parseAlbumName(item.name)
                        val q = listOf(p.artist, p.album).filter { it.isNotBlank() }.joinToString(" ")
                        if (q.isBlank()) return@async
                        val r = runCatching { EclipseMusicClient.search(ours, q) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull() ?: return@async
                        val art = r.albums.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
                            ?: r.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
                        if (art != null) covers[item.stableKey] = art
                    }
                }.awaitAll()
            }
        }
    }

    // ---- names ----

    internal data class AlbumName(val artist: String, val album: String, val year: String?)

    private val YEAR = Regex("""[(\[](19\d\d|20\d\d)[)\]]""")
    private val TAGS = Regex("""[\[(][^\])]*[\])]""")
    private val TRACK_NO = Regex("""^\s*(?:(?:cd|disc)\s*\d+\s*[-_. ]+)?(\d{1,3})(?:[-_.](\d{1,3}))?\s*[-_. )]+\s*""", RegexOption.IGNORE_CASE)

    /** "Coldplay - Mylo Xyloto (2011) [FLAC 24bit]" -> Coldplay / Mylo Xyloto / 2011. */
    internal fun parseAlbumName(raw: String): AlbumName {
        val name = raw.substringBeforeLast('.').takeIf { raw.endsWith(".zip", true) || raw.endsWith(".rar", true) } ?: raw
        val year = YEAR.find(name)?.groupValues?.get(1)
        val clean = TAGS.replace(name, " ").replace('_', ' ').replace(Regex("""\s+"""), " ").trim().trim('-', ' ', '.')
        val parts = clean.split(" - ", limit = 2)
        return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            AlbumName(parts[0].trim(), parts[1].trim().trim('-', ' '), year)
        } else {
            AlbumName("", clean.ifBlank { raw }, year)
        }
    }

    /** Sort key: "05" -> 5, "2-05" (disc 2) -> 2005. */
    internal fun trackNumber(fileName: String): Int? {
        val g = TRACK_NO.find(fileName.substringAfterLast('/'))?.groupValues ?: return null
        val first = g[1].toIntOrNull() ?: return null
        val second = g.getOrNull(2)?.toIntOrNull() ?: return first
        return first * 1000 + second
    }

    /** "03 - Coldplay - Paradise.flac" -> "Paradise". */
    internal fun cleanSongTitle(fileName: String, artist: String): String {
        var t = fileName.substringAfterLast('/').substringBeforeLast('.')
        t = TRACK_NO.replaceFirst(t, "")
        if (artist.isNotBlank() && t.startsWith("$artist - ", ignoreCase = true)) t = t.substring(artist.length + 3)
        t = t.replace('_', ' ').trim()
        return t.ifBlank { fileName }
    }
}
