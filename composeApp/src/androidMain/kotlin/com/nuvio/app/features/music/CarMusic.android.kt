package com.nuvio.app.features.music

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.core.ui.background.AppBackgroundStorage
import com.nuvio.app.core.ui.reapplyAppDefaultLocale
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.shonti.ShontiEdition
import com.nuvio.app.shonti.ShontiStorage
import com.nuvio.app.shonti.heEn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * What a car shows (Android Auto): three tabs, the charts, the viewer's own music and, apart from both, podcasts.
 * A tap there starts the song in [MusicPlayer], exactly as a tap on the phone does.
 *
 * Every item's id says which list it is in, and lists are read again when needed: the car may keep showing a list
 * after Android has closed the app and started it anew.
 */
internal object CarMusic : MediaLibrarySession.Callback {
    private const val TAG = "CarMusic"
    private const val ROOT = "root"
    private const val CHARTS = "charts"
    private const val MINE = "mine"
    private const val PODCAST_TAB = "podcasts"
    private const val LIKED = "liked"
    private const val RECENT = "recent"
    private const val CARRY_ON = "carry"
    private const val PLAYLIST = "playlist:"
    private const val SHELF = "shelf:"
    private const val ALBUM = "album:"
    private const val SHOW = "show:"
    private const val SEARCH = "search:"
    private const val PLAY = "play:"
    /** Between a list's id and the song's. */
    private const val IN_LIST = '\u001F'
    /** All of a list goes to the car in one message, which Android limits in size. */
    private const val MOST_ITEMS = 100
    private const val CHARTS_GOOD_FOR_MS = 30 * 60_000L

    private val skipBack = SessionCommand("com.nuvio.app.music.SKIP_BACK", Bundle.EMPTY)
    private val skipOn = SessionCommand("com.nuvio.app.music.SKIP_ON", Bundle.EMPTY)

    /** Who may read the lists: Android Auto and the assistant. Everyone else only gets the playing song's controls. */
    private val carApps = setOf(
        "com.google.android.projection.gearhead",
        "com.google.android.googlequicksearchbox",
        "com.google.android.carassistant",
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started: Deferred<Unit>? = null
    private var following = false
    private var charts: List<MusicShelf> = emptyList()
    private var chartsAt = 0L
    /** The last search's songs: a tap on one of them must not search again. */
    private var found: Pair<String, MusicSearchResult>? = null

    /**
     * A car can start the music with the app closed, when no screen has prepared anything: here is the part of
     * MainActivity's preparations that the music needs. With the app open there is nothing left to do.
     */
    fun start(context: Context) {
        if (started != null) return
        if (MusicAudioEngine.isInitialized) {
            started = scope.async { }
            return
        }
        ShontiEdition.initialize(context)
        ThemeSettingsStorage.initialize(context)
        reapplyAppDefaultLocale()
        AppBackgroundStorage.initialize(context)
        SyncClientIdentityStorage.initialize(context)
        AddonHttpClientProvider.initialize(context)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        ProfilePinCacheStorage.initialize(context)
        DebridSettingsStorage.initialize(context)
        ShontiStorage.initialize(context)
        MusicAudioEngine.initialize(context)
        // The debrid keys are kept for each profile.
        started = scope.async {
            runCatching { ProfileRepository.loadCachedProfiles() }.onFailure { Log.w(TAG, "profiles", it) }
            reapplyAppDefaultLocale()
        }
    }

    /** Keeps the buttons and the lists in the car up to date. */
    fun follow(session: MediaLibrarySession) {
        if (following) return
        following = true
        scope.launch {
            MusicPlayer.state.map { it.isPodcast }.distinctUntilChanged().collect { session.setMediaButtonPreferences(buttons(it)) }
        }
        scope.launch {
            MusicPlayer.state.map { it.error }.distinctUntilChanged().collect { if (it != null) session.sendError(SessionError(SessionError.ERROR_IO, it)) }
        }
        fun changed(vararg lists: String) = lists.forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
        scope.launch { MusicLibrary.liked.drop(1).collect { changed(LIKED) } }
        scope.launch { MusicLibrary.recent.drop(1).collect { changed(RECENT) } }
        scope.launch { MusicLibrary.playlists.drop(1).collect { changed(MINE) } }
        scope.launch { PodcastLibrary.shows.drop(1).collect { changed(PODCAST_TAB) } }
        // Not at every second of progress: only when an episode joins or leaves the list.
        scope.launch { PodcastLibrary.heard.map { heard -> heard.filter { !it.done }.map { it.track.id } }.distinctUntilChanged().drop(1).collect { changed(PODCAST_TAB) } }
    }

    /** An episode gets −15 and +30 in place of previous and next. */
    private fun buttons(podcast: Boolean): List<CommandButton> = if (!podcast) emptyList() else listOf(
        CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15)
            .setDisplayName(heEn("15 שניות אחורה", "Back 15 seconds"))
            .setSessionCommand(skipBack)
            .setSlots(CommandButton.SLOT_BACK)
            .build(),
        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
            .setDisplayName(heEn("30 שניות קדימה", "Forward 30 seconds"))
            .setSessionCommand(skipOn)
            .setSlots(CommandButton.SLOT_FORWARD)
            .build(),
    )

    // ---- what the car asks ----

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(skipBack).add(skipOn).build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands)
            .setMediaButtonPreferences(buttons(MusicPlayer.state.value.isPodcast))
            .build()
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        when (customCommand) {
            skipBack -> MusicPlayer.skip(-MusicPlayer.SKIP_BACK_MS)
            skipOn -> MusicPlayer.skip(MusicPlayer.SKIP_ON_MS)
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun mayBrowse(controller: MediaSession.ControllerInfo) = controller.packageName in carApps || controller.isTrusted

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        return Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Shonti Music"), null))
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = list(browser, page, pageSize) { children(parentId) }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        scope.launch {
            val count = runCatching { searchItems(query).size }.getOrDefault(0)
            session.notifySearchResultChanged(browser, query, count, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = list(browser, page, pageSize) { searchItems(query) }

    /**
     * A tap on a song, or "play … on Shonti" by voice. The queue starts it, and the session's player gets its sound
     * from there: nothing may be put into it here, so the answer is always "no items".
     */
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val item = mediaItems.getOrNull(startIndex.coerceAtLeast(0))
        if (item != null) scope.launch {
            try {
                started?.await()
                val query = item.requestMetadata.searchQuery
                if (query != null) playSearched(query) else play(item.mediaId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "play from the car", e)
                mediaSession.sendError(SessionError(SessionError.ERROR_IO, heEn("לא הצלחנו לנגן. בדקו את החיבור ונסו שוב", "Could not play. Check your connection and try again")))
            }
        }
        return noItems()
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> = noItems()

    /** Play was pressed in the car with nothing queued. */
    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (mayBrowse(controller)) scope.launch {
            started?.await()
            carryOn()
        }
        return noItems()
    }

    private fun <T> noItems(): ListenableFuture<T> = Futures.immediateFailedFuture(UnsupportedOperationException("The queue plays it"))

    private fun list(
        browser: MediaSession.ControllerInfo,
        page: Int,
        pageSize: Int,
        load: suspend () -> List<MediaItem>,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!mayBrowse(browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        val answer = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
        scope.launch {
            val result = try {
                started?.await()
                val items = load().take(MOST_ITEMS)
                val from = (page.toLong() * pageSize).coerceIn(0, items.size.toLong()).toInt()
                LibraryResult.ofItemList(items.subList(from, (from + pageSize.toLong()).coerceAtMost(items.size.toLong()).toInt()), null)
            } catch (e: Throwable) {
                Log.w(TAG, "list for the car", e)
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
            answer.set(result)
        }
        return answer
    }

    // ---- the lists ----

    private suspend fun children(id: String): List<MediaItem> = when {
        id == ROOT -> listOf(
            folder(CHARTS, heEn("מצעדים", "Charts")),
            folder(MINE, heEn("שלי", "Mine")),
            folder(PODCAST_TAB, heEn("פודקאסטים", "Podcasts"), grid = true),
        )

        id == CHARTS -> charts().flatMap { shelf ->
            if (shelf.tracks.isNotEmpty()) listOf(folder(SHELF + shelf.key, shelf.title, art = shelf.tracks.first().artworkUrl, group = heEn("שירים", "Songs")))
            else shelf.albums.take(12).map { albumItem(it, shelf.title) }
        }

        id == MINE -> listOf(
            folder(LIKED, heEn("שירים שאהבתי", "Liked songs"), art = MusicLibrary.liked.value.firstOrNull()?.artworkUrl),
            folder(RECENT, heEn("הושמעו לאחרונה", "Recently played"), art = MusicLibrary.recent.value.firstOrNull()?.artworkUrl),
        ) + MusicLibrary.playlists.value.map {
            folder(PLAYLIST + it.id, it.name, art = it.tracks.firstOrNull()?.artworkUrl, group = heEn("הפלייליסטים שלי", "My playlists"))
        }

        id == PODCAST_TAB -> podcastTab()
        id.startsWith(SHOW) -> {
            val heard = PodcastLibrary.heard.value
            PodcastDirectory.episodes(decode(PodcastShow.serializer(), id, SHOW)).take(MOST_ITEMS).map { episode ->
                song(id, episode.track, episodeLine(episode, heard.firstOrNull { it.track.sameAs(episode.track) }))
            }
        }

        else -> songs(id).map { song(id, it, it.artist) }
    }

    private suspend fun podcastTab(): List<MediaItem> {
        val carry = PodcastLibrary.heard.value.filter { !it.done }.take(10).map {
            song(CARRY_ON, it.track, leftText(it) ?: it.track.artist, heEn("המשך האזנה", "Carry on listening"))
        }
        val mine = PodcastLibrary.shows.value.map { showItem(it, heEn("הפודקאסטים שלי", "My podcasts")) }
        // Without the chart (no connection, or refused) the viewer's own are still there.
        val top = runCatching { PodcastDirectory.chart("il") }.getOrElse { if (carry.isEmpty() && mine.isEmpty()) throw it else emptyList() }
        return carry + mine + top.map { showItem(it, heEn("המובילים בישראל", "Top in Israel")) }
    }

    private suspend fun charts(): List<MusicShelf> {
        val now = MusicPlatform.wallClockMs()
        if (charts.isEmpty() || now - chartsAt !in 0 until CHARTS_GOOD_FOR_MS) {
            val fresh = MusicLibrary.shelves()
            if (fresh.isNotEmpty()) {
                charts = fresh
                chartsAt = now
            }
        }
        return charts.ifEmpty { throw MusicAddonException("No charts") }
    }

    private suspend fun search(query: String): MusicSearchResult =
        found?.takeIf { it.first == query }?.second ?: MusicLibrary.search(query).also { if (!it.isEmpty) found = query to it }

    private suspend fun searchItems(query: String): List<MediaItem> {
        started?.await()
        val songs = search(query).tracks.take(30).map { song(SEARCH + query, it, it.artist, heEn("שירים", "Songs")) }
        val shows = runCatching { PodcastDirectory.search(query) }.getOrDefault(emptyList()).take(10).map { showItem(it, heEn("פודקאסטים", "Podcasts")) }
        return songs + shows
    }

    private suspend fun songs(list: String): List<MusicTrack> = when {
        list == LIKED -> MusicLibrary.liked.value
        list == RECENT -> MusicLibrary.recent.value
        list == CARRY_ON -> PodcastLibrary.heard.value.filter { !it.done }.map { it.track }
        list.startsWith(PLAYLIST) -> MusicLibrary.playlist(list.removePrefix(PLAYLIST))?.tracks.orEmpty()
        list.startsWith(SHELF) -> charts().firstOrNull { it.key == list.removePrefix(SHELF) }?.tracks.orEmpty()
        list.startsWith(ALBUM) -> EclipseMusicClient.albumTracks(decode(MusicAlbum.serializer(), list, ALBUM))
        list.startsWith(SHOW) -> PodcastDirectory.episodes(decode(PodcastShow.serializer(), list, SHOW)).map { it.track }
        list.startsWith(SEARCH) -> search(list.removePrefix(SEARCH)).tracks
        else -> emptyList()
    }

    // ---- playing ----

    private suspend fun play(mediaId: String) {
        val (list, song) = mediaId.removePrefix(PLAY).split(IN_LIST, limit = 2).takeIf { it.size == 2 } ?: return
        val songs = songs(list)
        val at = songs.indexOfFirst { it.key() == song }
        when {
            at < 0 -> throw MusicAddonException("Not in the list any more")
            // Started ones are of different shows: the one that was picked, and not the others after it.
            list == CARRY_ON -> playEpisode(songs[at], listOf(songs[at]))
            songs[at].isPodcast -> playEpisode(songs[at], songs)
            else -> MusicPlayer.playQueue(songs, at)
        }
    }

    private suspend fun playSearched(query: String) {
        if (query.isBlank()) return carryOn()
        // A podcast only when its very name was said: everything else is a song.
        val show = PodcastLibrary.shows.value.firstOrNull { sameName(it.title, query) }
            ?: runCatching { PodcastDirectory.search(query) }.getOrDefault(emptyList()).take(3).firstOrNull { sameName(it.title, query) }
        val songs = search(query).tracks
        val namesSong = songs.take(3).any { sameName(it.title, query) || sameName(it.artist, query) }
        if (show != null && !namesSong) {
            val episodes = PodcastDirectory.episodes(show).map { it.track }
            if (episodes.isNotEmpty()) return playEpisode(episodes.first(), episodes)
        }
        if (songs.isEmpty()) throw MusicAddonException("Nothing found")
        MusicPlayer.playQueue(songs)
    }

    /** What was paused, or else the songs played last. */
    private fun carryOn() {
        val now = MusicPlayer.state.value
        if (now.current != null) {
            if (!now.isPlaying) MusicPlayer.togglePlay()
            return
        }
        MusicPlayer.playQueue(MusicLibrary.recent.value)
    }

    private fun sameName(one: String, other: String) = bare(one).let { it.isNotEmpty() && it == bare(other) }

    private fun bare(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    private fun MusicTrack.key() = "$addonBase/$id"

    // ---- items ----

    private fun song(list: String, track: MusicTrack, line: String, group: String? = null): MediaItem = item(
        PLAY + list + IN_LIST + track.key(),
        MediaMetadata.Builder().setTitle(track.title).setSubtitle(line).setArtist(line).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(if (track.isPodcast) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC),
        track.artworkUrl,
        extras(group),
    )

    private fun albumItem(album: MusicAlbum, group: String): MediaItem =
        folder(ALBUM + json.encodeToString(MusicAlbum.serializer(), album), album.title, album.artist, album.artworkUrl, group)

    private fun showItem(show: PodcastShow, group: String): MediaItem =
        folder(SHOW + json.encodeToString(PodcastShow.serializer(), show), show.title, show.author, show.artworkUrl, group)

    private fun folder(id: String, title: String, line: String = "", art: String? = null, group: String? = null, grid: Boolean = false): MediaItem = item(
        id,
        MediaMetadata.Builder().setTitle(title).setSubtitle(line.ifBlank { null }).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
        art,
        extras(group).apply {
            if (grid) putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
        },
    )

    private fun item(id: String, about: MediaMetadata.Builder, art: String?, extras: Bundle): MediaItem =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(about.setArtworkUri(CarArtProvider.uriFor(art)).setExtras(extras).build()).build()

    private fun extras(group: String?) = Bundle().apply {
        if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, id: String, prefix: String): T =
        json.decodeFromString(serializer, id.removePrefix(prefix))
}
