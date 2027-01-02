@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.shonti.music

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch
import com.nuvio.tv.shonti.heEn

/** The music screen's route (side menu entry). */
const val MUSIC_ROUTE = "shonti_music"

internal val MusicPink = Color(0xFFE5446D)

/** The music screen's two halves: songs, and podcasts on their own. Stays as it was for the next visit. */
private var podcastsTab by mutableStateOf(false)

/** The song whose actions dialog is open (long press on a song). */
private var actionsFor by mutableStateOf<MusicTrack?>(null)

/** The bottom bar's "Open" button while the bar shows: a sideways press on a song row goes straight to it. */
internal val LocalBarFocus = androidx.compose.runtime.staticCompositionLocalOf<FocusRequester?> { null }

private sealed interface MusicPage {
    data object Home : MusicPage
    data class Search(val query: String) : MusicPage
    data class Album(val album: MusicAlbum) : MusicPage
    data class Artist(val artist: MusicArtist) : MusicPage
    data class Tracks(val title: String, val tracks: List<MusicTrack>) : MusicPage
    data class Playlist(val id: String) : MusicPage
    data class PodcastSearch(val query: String) : MusicPage
    data class Podcast(val show: PodcastShow) : MusicPage
    data object Addons : MusicPage
    data object NowPlaying : MusicPage
}

/**
 * ShontiNuvio TV "מוזיקה" (side menu): music add-ons in the Eclipse format, "Shonti Music" preinstalled
 * (Israeli + world charts, search of any song / artist / album). Songs keep playing while the viewer browses
 * the app or, in launcher mode, other apps; a film starting stops them.
 */
@Composable
fun MusicScreen() {
    val stack = remember { mutableStateListOf<MusicPage>(MusicPage.Home) }
    val page = stack.last()
    val open: (MusicPage) -> Unit = { stack.add(it) }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

    val player by MusicPlayer.state.collectAsState()
    LaunchedEffect(Unit) { runCatching { MusicLibrary.refreshManifests() } }
    // A page that opens (playlist, album, search) takes the remote's focus, so the viewer sees where they are.
    val contentFocus = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val playFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }
    val homeSongFocus = remember { FocusRequester() }
    var firstPage by remember { mutableStateOf(true) }
    LaunchedEffect(stack.size, page) {
        val first = firstPage
        firstPage = false
        // also when coming back to Home (after deleting a playlist nothing had focus); not on the first open,
        // where the side menu keeps it
        if (stack.size > 1 || !first) {
            kotlinx.coroutines.delay(250)
            // the player opens on play / pause, not on the first small button
            val playing = MusicPlayer.state.value.current != null
            val target = when {
                playing && page == MusicPage.NowPlaying -> playFocus
                // back on Music's home: the playing song, not a chart button further down
                playing && page == MusicPage.Home -> homeSongFocus.also { runCatching { listState.scrollToItem(0) } }
                else -> contentFocus
            }
            runCatching { target.requestFocus() }
            // focus on a button lower down scrolled the page title (song name) out of view
            kotlinx.coroutines.delay(100)
            runCatching { listState.scrollToItem(0) }
        }
    }

    val playTracks: (List<MusicTrack>, Int) -> Unit = { tracks, index -> MusicPlayer.playQueue(tracks, index) }
    // The add-ons' shelves, loaded here: the Home hero (the chart's number 1) and the rows both use them.
    val addons by MusicLibrary.addons.collectAsState()
    var shelvesReload by remember { mutableIntStateOf(0) }
    val shelves by produceState<List<MusicShelf>?>(null, addons, shelvesReload) {
        value = null
        value = runCatching { MusicLibrary.shelves() }.getOrDefault(emptyList())
    }
    val heroShelf = shelves?.let { list -> list.firstOrNull { it.key.contains("top-il") && it.tracks.isNotEmpty() } ?: list.firstOrNull { it.key.contains("top-") && it.tracks.isNotEmpty() } }
    val openAlbum: (MusicAlbum) -> Unit = { open(MusicPage.Album(it)) }
    val openArtist: (MusicArtist) -> Unit = { open(MusicPage.Artist(it)) }
    val openPodcast: (PodcastShow) -> Unit = { open(MusicPage.Podcast(it)) }

    val title = when (page) {
        MusicPage.Home -> heEn("מוזיקה", "Music")
        is MusicPage.Search -> "\"${page.query}\""
        is MusicPage.Album -> page.album.title
        is MusicPage.Artist -> page.artist.name
        is MusicPage.Tracks -> page.title
        is MusicPage.Playlist -> MusicLibrary.playlist(page.id)?.name ?: heEn("פלייליסט", "Playlist")
        is MusicPage.PodcastSearch -> "\"${page.query}\""
        is MusicPage.Podcast -> page.show.title
        MusicPage.Addons -> heEn("תוספי מוזיקה", "Music add-ons")
        MusicPage.NowPlaying -> heEn("מתנגן עכשיו", "Now playing")
    }

    // The song playing: first on Music's home, and a bar along the bottom everywhere else (a bar that could only
    // be reached below every shelf was too far down for a remote).
    val atHomeTop by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    val showBar = player.current != null && page != MusicPage.NowPlaying && !(page == MusicPage.Home && atHomeTop)

    androidx.compose.runtime.CompositionLocalProvider(LocalBarFocus provides if (showBar) barFocus else null) {
    Box(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
        AmbientArtwork(player.current?.artworkUrl ?: heroShelf?.tracks?.firstOrNull()?.artworkUrl)
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 28.dp)) {
            if (page != MusicPage.Home && page != MusicPage.NowPlaying) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(MusicPink), contentAlignment = Alignment.Center) {
                    Text("🎵", fontSize = 26.sp)
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (page != MusicPage.Home && page != MusicPage.NowPlaying) Spacer(Modifier.height(16.dp))
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(24.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                state = listState,
                modifier = Modifier.weight(1f).focusRequester(contentFocus),
            ) {
                when (page) {
                    MusicPage.Home -> homePage(
                        player = player,
                        onOpenPlayer = { open(MusicPage.NowPlaying) },
                        playerFocus = homeSongFocus,
                        listState = listState,
                        shelves = shelves,
                        heroShelf = heroShelf,
                        onReload = { shelvesReload++ },
                        onAddons = { open(MusicPage.Addons) },
                        onSearch = { open(MusicPage.Search(it)) },
                        onPlay = playTracks,
                        onOpenAlbum = openAlbum,
                        onOpenList = { t, list -> open(MusicPage.Tracks(t, list)) },
                        onOpenPlaylist = { open(MusicPage.Playlist(it.id)) },
                        onSearchPodcasts = { open(MusicPage.PodcastSearch(it)) },
                        onOpenPodcast = openPodcast,
                    )
                    is MusicPage.PodcastSearch -> item(key = "podcasts_${page.query}") { PodcastSearchResults(page.query, openPodcast) }
                    is MusicPage.Podcast -> item(key = "podcast_${page.show.id}") { PodcastPage(page.show) }
                    is MusicPage.Playlist -> item(key = "playlist_${page.id}") {
                        UserPlaylistPage(page.id, playTracks, onDeleted = { if (stack.size > 1) stack.removeAt(stack.lastIndex) })
                    }
                    is MusicPage.Search -> item(key = "search_${page.query}") {
                        SearchResults(page.query, playTracks, openAlbum, openArtist)
                    }
                    is MusicPage.Album -> item(key = "album_${page.album.id}") { AlbumPage(page.album, playTracks) }
                    is MusicPage.Artist -> item(key = "artist_${page.artist.id}") { ArtistPage(page.artist, playTracks, openAlbum) }
                    is MusicPage.Tracks -> item(key = "tracks_${page.title}") {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (page.tracks.isEmpty()) Note(heEn("אין כאן שירים עדיין", "No songs here yet")) else {
                                PlayButtons(page.tracks, playTracks)
                                TrackColumn(page.tracks, playTracks)
                            }
                        }
                    }
                    MusicPage.Addons -> item(key = "addons") { AddonsPage() }
                    MusicPage.NowPlaying -> item(key = "now") {
                        if (player.isPodcast) EpisodePlayingPage(player, listState, playFocus, openPodcast)
                        else NowPlayingPage(player, listState, playFocus, openArtist)
                    }
                }
            }
            if (showBar) {
                Spacer(Modifier.height(10.dp))
                NowPlayingBar(player, barFocus, onOpen = { open(MusicPage.NowPlaying) })
                Spacer(Modifier.height(18.dp))
            }
        }
    }
    }
    actionsFor?.let { track -> TrackActionsDialog(track, onDismiss = { actionsFor = null }) }
    if (lyricsOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { lyricsOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            MusicLyricsScreen(player, onClose = { lyricsOpen = false })
        }
    }
    if (clipOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            MusicClipScreen(player, onClose = { clipOpen = false })
        }
    }
}

/** Shows the song's clip full screen, like Spotify's music videos (🎬). Back returns to sound only. */
private var clipOpen by mutableStateOf(false)

/** The song's words, full screen (🎤). */
private var lyricsOpen by mutableStateOf(false)

@Composable
private fun MusicClipScreen(state: MusicPlayerState, onClose: () -> Unit) {
    val track = state.current
    var source by remember(track?.id) { mutableStateOf<com.nuvio.tv.data.trailer.TrailerPlaybackSource?>(null) }
    var failed by remember(track?.id) { mutableStateOf(false) }
    var startAt by remember(track?.id) { mutableStateOf(0L) }
    var position by remember(track?.id) { mutableStateOf(0L) }
    var started by remember(track?.id) { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var seekToken by remember(track?.id) { mutableIntStateOf(0) }
    var seekDelta by remember(track?.id) { mutableStateOf(0L) }
    val keys = remember { FocusRequester() }

    // a new song (the clip ended, or ⏭) waits for its sound to load, then its clip takes over
    LaunchedEffect(track?.id, state.isLoading, state.youtubeId) {
        if (track == null || state.isLoading || state.youtubeId == null) return@LaunchedEffect
        val clip = runCatching { MusicPlayer.clipSource() }.getOrNull()
        if (clip == null) {
            failed = true
            kotlinx.coroutines.delay(2500)
            onClose()
            return@LaunchedEffect
        }
        startAt = MusicPlayer.pauseForClip()
        position = startAt
        source = clip
    }
    LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
    val close = {
        if (source != null) MusicPlayer.resumeAfterClip(position)
        onClose()
    }
    BackHandler { close() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(keys)
            .focusable()
            .onPreviewKeyEvent { e ->
                // Back closes on key up and eats both halves: closing on key down let the key up reach the
                // music page underneath, which went back to Home.
                if (e.key == Key.Back) {
                    if (e.type == KeyEventType.KeyUp) close()
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause -> { paused = !paused; true }
                    Key.DirectionLeft -> { seekDelta = -10_000; seekToken++; true }
                    Key.DirectionRight -> { seekDelta = 10_000; seekToken++; true }
                    Key.MediaNext -> { MusicPlayer.next(); true }
                    Key.MediaPrevious -> { MusicPlayer.previous(); true }
                    else -> false
                }
            },
    ) {
        val clip = source
        if (clip != null) {
            com.nuvio.tv.ui.components.TrailerPlayer(
                trailerUrl = clip.videoUrl,
                trailerAudioUrl = clip.audioUrl,
                isPlaying = true,
                isPaused = paused,
                onEnded = {
                    if (state.hasNext) MusicPlayer.next() else { position = 0; close() }
                },
                onError = { close() },
                stallTimeoutMs = com.nuvio.tv.core.player.TrailerStallWatch.VIEWER_TIMEOUT_MS,
                onFirstFrameRendered = {
                    // start the clip where the sound was
                    if (!started && startAt > 3_000) {
                        seekDelta = startAt
                        seekToken++
                    }
                    started = true
                },
                seekRequestToken = seekToken,
                seekDeltaMs = seekDelta,
                onProgressChanged = { pos, _ -> position = pos },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(Modifier.align(Alignment.BottomStart).padding(40.dp)) {
            if (track != null) {
                Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            }
            Text(
                when {
                    failed -> heEn("אין קליפ לשיר הזה, חוזרים לשיר", "No video for this song, back to the song")
                    clip == null -> heEn("טוען קליפ…", "Loading video…")
                    paused -> heEn("⏸ מושהה · OK להמשך · חזרה: לשיר בלבד", "⏸ Paused · OK to resume · Back: song only")
                    else -> heEn("OK השהייה · ימינה או שמאלה 10 שניות · חזרה: לשיר בלבד", "OK pause · right or left 10 seconds · Back: song only")
                },
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 14.sp,
            )
        }
    }
}

// ---------------- home ----------------

private fun LazyListScope.homePage(
    player: MusicPlayerState,
    onOpenPlayer: () -> Unit,
    playerFocus: FocusRequester,
    listState: androidx.compose.foundation.lazy.LazyListState,
    shelves: List<MusicShelf>?,
    heroShelf: MusicShelf?,
    onReload: () -> Unit,
    onAddons: () -> Unit,
    onSearch: (String) -> Unit,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onOpenList: (String, List<MusicTrack>) -> Unit,
    onOpenPlaylist: (MusicUserPlaylist) -> Unit,
    onSearchPodcasts: (String) -> Unit,
    onOpenPodcast: (PodcastShow) -> Unit,
) {
    if (player.current != null) item(key = "now_playing") { HomeNowPlaying(player, playerFocus, onOpenPlayer) }
    item(key = "tabs") { MusicTabs() }
    if (podcastsTab) return podcastHomePage(listState, onSearchPodcasts, onOpenPodcast)
    if (heroShelf != null) item(key = "hero") { HomeHero(heroShelf, onOpenList) }
    item(key = "tiles") { HomeTiles(onSearch, onOpenList, onAddons) }
    item(key = "my_playlists") { MyPlaylistsRow(onOpenPlaylist) }
    item(key = "shelves") { Shelves(listState, shelves, onReload, onPlay, onOpenAlbum, onOpenList) }
}

/**
 * The music screen's backdrop: the playing song's cover (or the chart's number 1), loaded tiny and
 * stretched so it reads as soft colour, fading into the page's own background. No blur effect
 * (it needs Android 12), nothing that animates, so it costs nothing on slow boxes.
 */
@Composable
private fun AmbientArtwork(url: String?) {
    if (url.isNullOrBlank()) return
    val context = LocalContext.current
    val request = remember(url) { coil3.request.ImageRequest.Builder(context).data(url).size(40, 40).build() }
    val bg = NuvioTheme.colors.Background
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.55f,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to bg.copy(alpha = 0.30f),
                    0.45f to bg.copy(alpha = 0.75f),
                    0.8f to bg,
                )
            )
        )
    }
}

/** First on Music's home while a song plays: what it is, its controls, and the way into the full player. */
@Composable
private fun HomeNowPlaying(state: MusicPlayerState, openFocus: FocusRequester, onOpen: () -> Unit) {
    val track = state.current ?: return
    val shape = RoundedCornerShape(18.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(16.dp),
    ) {
        Artwork(track.artworkUrl, Modifier.size(150.dp), shape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(heEn("מתנגן עכשיו", "Now playing"), color = MusicPink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(track.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 28.sp, lineHeight = 32.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                state.error ?: "${track.artist} · ${formatTime(state.positionMs)} / ${formatTime(state.durationMs)}",
                color = if (state.error != null) NuvioTheme.colors.Error else Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                Pill(heEn("🎵 לנגן המלא", "🎵 Full player"), filled = false, modifier = Modifier.focusRequester(openFocus), onClick = onOpen)
                Controls(state)
                if (state.youtubeId != null) Pill("🎬", filled = false) { clipOpen = true }
            }
        }
    }
}

/** The top of Music: the chart's number 1, big, with a button to play the whole chart. */
@Composable
private fun HomeHero(shelf: MusicShelf, onOpenList: (String, List<MusicTrack>) -> Unit) {
    val track = shelf.tracks.firstOrNull() ?: return
    val liked by MusicLibrary.liked.collectAsState()
    val isLiked = liked.any { it.sameAs(track) }
    val shape = RoundedCornerShape(20.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(44.dp), modifier = Modifier.padding(top = 8.dp)) {
        Artwork(track.artworkUrl, Modifier.size(260.dp).shadow(24.dp, shape), shape)
        Column(Modifier.weight(1f)) {
            Text(
                "#1 · ${shelf.title}",
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MusicPink).padding(horizontal = 12.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(track.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 54.sp, lineHeight = 58.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color.White.copy(alpha = 0.8f), fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Pill(heEn("▶ נגן את המצעד", "▶ Play the chart"), filled = true) { MusicPlayer.playQueue(shelf.tracks, 0) }
                Pill(heEn("🔀 ערבוב", "🔀 Shuffle"), filled = false) { MusicPlayer.playQueue(shelf.tracks, shelf.tracks.indices.random(), shuffle = true) }
                Pill(heEn("☰ כל המצעד", "☰ Whole chart"), filled = false) { onOpenList(shelf.title, shelf.tracks) }
                Pill(if (isLiked) "❤️" else "🤍", filled = false) { MusicLibrary.toggleLike(track) }
            }
        }
    }
}

/** Big coloured tiles under the hero: search, liked songs, recently played, add-ons. */
@Composable
private fun MusicTabs() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        Pill(heEn("🎵 שירים", "🎵 Songs"), filled = !podcastsTab) { podcastsTab = false }
        Pill(heEn("🎙️ פודקאסטים", "🎙️ Podcasts"), filled = podcastsTab) { podcastsTab = true }
    }
}

@Composable
private fun HomeTiles(onSearch: (String) -> Unit, onOpenList: (String, List<MusicTrack>) -> Unit, onAddons: () -> Unit) {
    val liked by MusicLibrary.liked.collectAsState()
    val recent by MusicLibrary.recent.collectAsState()
    var asking by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Tile("🔍", heEn("חיפוש", "Search"), heEn("שיר, זמר או אלבום", "Song, artist or album"), Color(0xFF3B2A6B), Color(0xFF2A1D4D), Modifier.weight(1f)) { asking = true }
        Tile("❤️", heEn("אהבתי", "Liked"), heEn("${liked.size} שירים", "${liked.size} songs"), Color(0xFFE5446D), Color(0xFF9B2D6E), Modifier.weight(1f)) {
            onOpenList(heEn("אהבתי", "Liked"), liked)
        }
        Tile("🕘", heEn("שמעתי לאחרונה", "Recently played"), heEn("${recent.size} שירים", "${recent.size} songs"), Color(0xFF2C7BE5), Color(0xFF5A3FD0), Modifier.weight(1f)) {
            onOpenList(heEn("שמעתי לאחרונה", "Recently played"), recent)
        }
        Tile("🧩", heEn("תוספים", "Add-ons"), heEn("מקורות מוזיקה", "Music sources"), Color(0xFF1FA67A), Color(0xFF16707A), Modifier.weight(1f), onClick = onAddons)
    }
    // A button that opens a small dialog: a text field right on the page took the remote's focus
    // and the viewer could not leave it after closing the keyboard.
    if (asking) NameDialog(
        title = heEn("חיפוש מוזיקה", "Search music"),
        initial = "",
        placeholder = heEn("שיר, זמר או אלבום", "Song, artist or album"),
        saveLabel = heEn("🔍 חיפוש", "🔍 Search"),
        imeAction = ImeAction.Search,
        onDismiss = { asking = false },
    ) { query ->
        asking = false
        onSearch(query.trim())
    }
}

@Composable
private fun Tile(icon: String, title: String, subtitle: String, from: Color, to: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.height(84.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(from, to))).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(icon, fontSize = 30.sp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A chart's top 10: the place in a big outlined number, then the cover (like Netflix's top 10). */
@Composable
private fun RankedCard(rank: Int, track: MusicTrack, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.height(170.dp), contentAlignment = Alignment.BottomCenter) {
            Text(
                rank.toString(),
                style = androidx.compose.ui.text.TextStyle(
                    fontSize = 140.sp,
                    lineHeight = 140.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White.copy(alpha = 0.78f),
                    drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f),
                ),
                maxLines = 1,
                modifier = Modifier.offset(x = 14.dp, y = 18.dp),
            )
        }
        CoverCard(track.title, track.artist, track.artworkUrl, onLongClick = { actionsFor = track }, onClick = onClick)
    }
}

@Composable
private fun Shelves(
    listState: androidx.compose.foundation.lazy.LazyListState,
    shelves: List<MusicShelf>?,
    onReload: () -> Unit,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onOpenList: (String, List<MusicTrack>) -> Unit,
) {
    val list = shelves
    when {
        list == null -> Note(heEn("טוען מוזיקה…", "Loading music…"))
        list.isEmpty() -> Column {
            Note(heEn("לא הצלחנו לטעון מוזיקה. בדקו את החיבור לאינטרנט.", "Could not load music. Check your internet connection."))
            Pill(heEn("↻ נסו שוב", "↻ Try again"), filled = true) { onReload() }
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
            list.forEach { shelf ->
                var shelfTop by remember { mutableIntStateOf(0) }
                val scope = rememberCoroutineScope()
                Column(
                    Modifier
                        .onGloballyPositioned { shelfTop = it.positionInParent().y.toInt() }
                        .onFocusChanged {
                            if (it.hasFocus) scope.launch {
                                // Scroll the list so the shelf's title row sits at the top: bring-into-view only
                                // showed the focused card and left the title and "All" under the top edge.
                                kotlinx.coroutines.delay(150)
                                val index = listState.layoutInfo.visibleItemsInfo.firstOrNull { item -> item.key == "shelves" }?.index
                                    ?: return@launch
                                runCatching { listState.animateScrollToItem(index, shelfTop) }
                            }
                        },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                        SectionTitle(shelf.title)
                        if (shelf.tracks.isNotEmpty()) {
                            Spacer(Modifier.width(16.dp))
                            Pill(heEn("הכל", "All"), filled = false) { onOpenList(shelf.title, shelf.tracks) }
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                        if (shelf.tracks.isNotEmpty()) {
                            val ranked = shelf.key.contains("top-")
                            itemsIndexed(shelf.tracks.take(30), key = { i, t -> "${i}_${t.id}" }) { i, track ->
                                // A chart's top 10: the place in big outlined numbers beside the cover.
                                if (ranked && i < 10) RankedCard(i + 1, track) { onPlay(shelf.tracks, i) }
                                else CoverCard(track.title, track.artist, track.artworkUrl, rank = if (ranked) i + 1 else null, onLongClick = { actionsFor = track }) {
                                    onPlay(shelf.tracks, i)
                                }
                            }
                        } else {
                            items(shelf.albums.take(30), key = { "${it.addonBase}_${it.id}" }) { album ->
                                CoverCard(album.title, album.artist, album.artworkUrl) { onOpenAlbum(album) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- search / album / artist ----------------

@Composable
private fun SearchResults(
    query: String,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onOpenArtist: (MusicArtist) -> Unit,
) {
    val result by produceState<MusicSearchResult?>(null, query) {
        value = runCatching { MusicLibrary.search(query) }.getOrDefault(MusicSearchResult())
    }
    val r = result
    when {
        r == null -> Note(heEn("מחפש…", "Searching…"))
        r.isEmpty -> Note(heEn("לא נמצא כלום עבור \"$query\"", "Nothing found for \"$query\""))
        else -> Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            if (r.artists.isNotEmpty()) Column {
                SectionTitle(heEn("זמרים", "Artists"))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(r.artists.take(20), key = { "${it.addonBase}_${it.id}" }) { a ->
                        CoverCard(a.name, "", a.artworkUrl, round = true) { onOpenArtist(a) }
                    }
                }
            }
            if (r.tracks.isNotEmpty()) Column {
                SectionTitle(heEn("שירים", "Songs"))
                TrackColumn(r.tracks.take(30), onPlay)
            }
            if (r.albums.isNotEmpty()) Column {
                SectionTitle(heEn("אלבומים", "Albums"))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(r.albums.take(20), key = { "${it.addonBase}_${it.id}" }) { a ->
                        CoverCard(a.title, a.artist, a.artworkUrl) { onOpenAlbum(a) }
                    }
                }
            }
            if (r.playlists.isNotEmpty()) Column {
                SectionTitle(heEn("פלייליסטים", "Playlists"))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(r.playlists.take(20), key = { "${it.addonBase}_${it.id}" }) { a ->
                        CoverCard(a.title, a.artist, a.artworkUrl) { onOpenAlbum(a) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumPage(album: MusicAlbum, onPlay: (List<MusicTrack>, Int) -> Unit) {
    val tracks by produceState<List<MusicTrack>?>(null, album) {
        value = runCatching { EclipseMusicClient.albumTracks(album) }.getOrDefault(emptyList())
    }
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Artwork(album.artworkUrl, Modifier.size(260.dp), RoundedCornerShape(14.dp))
            if (album.artist.isNotBlank()) Text(album.artist, color = NuvioTheme.colors.TextSecondary)
            Text(
                listOfNotNull(if (album.isPlaylist) heEn("פלייליסט", "Playlist") else heEn("אלבום", "Album"), album.year, tracks?.size?.let { heEn("$it שירים", "$it songs") }).joinToString(" · "),
                color = NuvioTheme.colors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val list = tracks
            when {
                list == null -> Note(heEn("טוען…", "Loading…"))
                list.isEmpty() -> Note(heEn("אין שירים לנגן כאן", "No songs to play here"))
                else -> {
                    PlayButtons(list, onPlay)
                    TrackColumn(list, onPlay)
                }
            }
        }
    }
}

@Composable
private fun ArtistPage(artist: MusicArtist, onPlay: (List<MusicTrack>, Int) -> Unit, onOpenAlbum: (MusicAlbum) -> Unit) {
    val page by produceState<MusicArtistPage?>(null, artist) {
        value = runCatching { EclipseMusicClient.artist(artist) }.getOrDefault(MusicArtistPage(artist, emptyList(), emptyList()))
    }
    val p = page
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        when {
            p == null -> Note(heEn("טוען…", "Loading…"))
            p.topTracks.isEmpty() && p.albums.isEmpty() -> Note(heEn("אין שירים לזמר הזה", "No songs for this artist"))
            else -> {
                if (p.albums.isNotEmpty()) Column {
                    SectionTitle(heEn("אלבומים", "Albums"))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                        items(p.albums, key = { "${it.addonBase}_${it.id}" }) { a ->
                            CoverCard(a.title, a.year ?: "", a.artworkUrl) { onOpenAlbum(a) }
                        }
                    }
                }
                if (p.topTracks.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionTitle(heEn("השירים המובילים", "Top songs"))
                    PlayButtons(p.topTracks, onPlay)
                    TrackColumn(p.topTracks, onPlay)
                }
            }
        }
    }
}

@Composable
private fun PlayButtons(tracks: List<MusicTrack>, onPlay: (List<MusicTrack>, Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Pill(heEn("▶ ניגון", "▶ Play"), filled = true) { onPlay(tracks, 0) }
        Pill(heEn("🔀 ערבוב", "🔀 Shuffle"), filled = false) { MusicPlayer.playQueue(tracks, tracks.indices.random(), shuffle = true) }
    }
}

// ---------------- add-ons ----------------

@Composable
private fun AddonsPage() {
    val context = LocalContext.current
    val addons by MusicLibrary.addons.collectAsState()
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.widthIn(max = 900.dp)) {
        Note(heEn("תוספי מוזיקה בפורמט Eclipse. Shonti Music מותקן מראש: מצעדים ישראליים ועולמיים וחיפוש של כל שיר. אפשר להוסיף עוד תוספים בקישור. OK מדליק או מכבה תוסף, לחיצה ארוכה מסירה אותו.", "Music add-ons in Eclipse format. Shonti Music comes preinstalled: Israeli and world charts and search for any song. You can add more add-ons by link. OK turns an add-on on or off, long-press removes it."))
        addons.forEach { addon ->
            val shape = RoundedCornerShape(12.dp)
            Card(
                onClick = { MusicLibrary.setEnabled(addon, !addon.enabled) },
                onLongClick = {
                    if (addon.builtIn) Toast.makeText(context, heEn("את התוסף המובנה אפשר רק לכבות", "The built-in add-on can only be turned off"), Toast.LENGTH_SHORT).show()
                    else MusicLibrary.removeAddon(addon)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = CardDefaults.shape(shape),
                colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, focusedContainerColor = NuvioTheme.colors.FocusBackground),
                border = focusBorder(shape),
                scale = CardDefaults.scale(focusedScale = 1.02f),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(14.dp)) {
                    Artwork(addon.icon, Modifier.size(52.dp), RoundedCornerShape(10.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(addon.name, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold)
                        Text(
                            if (addon.builtIn) heEn("מובנה · ${addon.catalogs.size} שורות", "Built-in · ${addon.catalogs.size} rows") else addon.baseUrl,
                            color = NuvioTheme.colors.TextTertiary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        if (addon.enabled) heEn("● פעיל", "● On") else heEn("○ כבוי", "○ Off"),
                        color = if (addon.enabled) MusicPink else NuvioTheme.colors.TextTertiary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        RealDebridLink()
        SectionTitle(heEn("הוספת תוסף", "Add add-on"))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            singleLine = true,
            placeholder = { androidx.compose.material3.Text("https://…/manifest.json") },
            colors = musicFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        Pill(if (busy) heEn("מוסיף…", "Adding…") else heEn("＋ הוספה", "＋ Add"), filled = true) {
            if (busy || url.isBlank()) return@Pill
            busy = true
            scope.launch {
                MusicLibrary.addAddon(url.trim())
                    .onSuccess {
                        Toast.makeText(context, heEn("נוסף: ${it.name}", "Added: ${it.name}"), Toast.LENGTH_SHORT).show()
                        url = ""
                    }
                    .onFailure { Toast.makeText(context, heEn("לא הצלחנו להוסיף: ${it.message ?: "קישור לא תקין"}", "Could not add: ${it.message ?: "invalid link"}"), Toast.LENGTH_LONG).show() }
                busy = false
            }
        }
    }
}

/** Links the viewer's own Real-Debrid account, for the songs saved in it: a code typed on their site. */
@Composable
private fun RealDebridLink() {
    val linked by RealDebridMusic.linked.collectAsState()
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<RealDebridMusic.Link?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // Waits only while this page is open.
    LaunchedEffect(link) {
        val waiting = link ?: return@LaunchedEffect
        val done = RealDebridMusic.awaitLink(waiting)
        note = if (done) null else heEn("הקוד פג. אפשר לבקש קוד חדש", "The code ran out. You can ask for a new one")
        link = null
    }
    SectionTitle("Real-Debrid")
    Note(
        heEn(
            "מוזיקה ששמורה בחשבון ה-Real-Debrid שלכם תופיע במסך המוזיקה, ושירים לועזיים שנמצאים שם יתנגנו ממנו. החיבור נשמר רק במכשיר הזה ומשמש רק למוזיקה.",
            "Music saved in your Real-Debrid account shows on the music screen, and non-Hebrew songs found there play from it. The link stays on this device only and is used for music only.",
        ),
    )
    val waiting = link
    if (waiting != null && !linked) {
        Note(heEn("בטלפון או במחשב, פתחו את ${waiting.page} והקלידו את הקוד:", "On a phone or a computer, open ${waiting.page} and type this code:"))
        Text(waiting.code, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Black, style = MaterialTheme.typography.headlineMedium)
    }
    note?.let { Note(it) }
    Pill(
        when {
            linked -> heEn("ניתוק Real-Debrid", "Unlink Real-Debrid")
            busy -> heEn("רגע…", "One moment…")
            waiting != null -> heEn("ביטול", "Cancel")
            else -> heEn("חיבור Real-Debrid", "Link Real-Debrid")
        },
        filled = !linked && waiting == null,
    ) {
        if (busy) return@Pill
        if (waiting != null && !linked) {
            link = null
            return@Pill
        }
        busy = true
        note = null
        scope.launch {
            if (linked) {
                RealDebridMusic.unlink()
            } else {
                link = RealDebridMusic.startLink()
                if (link == null) note = heEn("לא הצלחנו להגיע ל-Real-Debrid. נסו שוב", "Could not reach Real-Debrid. Try again")
            }
            busy = false
        }
    }
}

// ---------------- now playing ----------------

@Composable
private fun NowPlayingBar(state: MusicPlayerState, openFocus: FocusRequester, onOpen: () -> Unit) {
    val track = state.current ?: return
    val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    Box(
        Modifier.fillMaxWidth().shadow(18.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
            .background(NuvioTheme.colors.BackgroundCard.copy(alpha = 0.94f)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Artwork(track.artworkUrl, Modifier.size(60.dp), RoundedCornerShape(12.dp))
            PlayingBars(state.isPlaying)
            Column(Modifier.weight(1f)) {
                Text(track.title, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    state.error ?: "${track.artist} · ${formatTime(state.positionMs)} / ${formatTime(state.durationMs)}",
                    color = if (state.error != null) NuvioTheme.colors.Error else NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            }
            Controls(state)
            if (state.youtubeId != null) Pill("🎬", filled = false) { clipOpen = true }
            Pill(heEn("פתיחה", "Open"), filled = false, modifier = Modifier.focusRequester(openFocus), onClick = onOpen)
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.10f)))
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp)
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(MusicPink, Color(0xFFB45CFF)))),
        )
    }
}

/** Three little pink bars beside the cover while a song plays (still, so nothing redraws). */
@Composable
private fun PlayingBars(playing: Boolean) {
    val c = if (playing) MusicPink else NuvioTheme.colors.TextTertiary
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.height(22.dp)) {
        listOf(10, 22, 15, 18).forEach { h -> Box(Modifier.width(4.dp).height(h.dp).clip(RoundedCornerShape(2.dp)).background(c)) }
    }
}

/**
 * A player arrow for the screen's direction. In Hebrew the row and the progress bar run right to left, so
 * "next" sits on the left and has to point left too ([rtl]); the glyphs do not flip by themselves.
 */
@Composable
internal fun towards(ltr: String, rtl: String): String =
    if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) rtl else ltr

@Composable
private fun Controls(state: MusicPlayerState) {
    if (state.isPodcast) return EpisodeControls(state)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(towards("⏮", "⏭"), filled = false) { MusicPlayer.previous() }
        Pill(
            when {
                state.isLoading -> "⏳"
                state.isPlaying -> "⏸"
                else -> "▶"
            },
            filled = true,
        ) { MusicPlayer.togglePlay() }
        Pill(towards("⏭", "⏮"), filled = false) { MusicPlayer.next() }
    }
}

/** A round player button: white and big for play / pause, smaller and glassy for the others. */
@Composable
internal fun RoundButton(text: String, size: androidx.compose.ui.unit.Dp, main: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (main) Color.White else Color.White.copy(alpha = 0.14f),
            contentColor = if (main) Color(0xFF1A0F2E) else Color.White,
            focusedContainerColor = if (main) Color.White else NuvioTheme.colors.FocusBackground,
            focusedContentColor = if (main) Color(0xFF1A0F2E) else NuvioTheme.colors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NowPlayingPage(
    state: MusicPlayerState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    playFocus: FocusRequester,
    onOpenArtist: (MusicArtist) -> Unit,
) {
    val track = state.current
    if (track == null) {
        Note(heEn("שום דבר לא מתנגן כרגע", "Nothing is playing right now"))
        return
    }
    val liked by MusicLibrary.liked.collectAsState()
    val isLiked = liked.any { it.sameAs(track) }
    val autoRadio by MusicRadio.auto.collectAsState()
    val context = LocalContext.current
    val coverShape = RoundedCornerShape(24.dp)
    val scope = rememberCoroutineScope()
    // A TV is 960dp wide: cover and song side by side, the queue below them. (Three columns left the song and
    // its buttons a strip 40dp wide.)
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        modifier = Modifier
            .padding(top = 8.dp)
            // coming back up from the queue shows the cover and the song name again, not only the button
            .onFocusChanged {
                if (it.hasFocus) scope.launch {
                    kotlinx.coroutines.delay(150)
                    runCatching { listState.animateScrollToItem(0) }
                }
            },
    ) {
        Artwork(track.artworkUrl, Modifier.size(250.dp).shadow(30.dp, coverShape), coverShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val playingFrom = if (state.fromDebrid) heEn("מתנגן עכשיו · דבריד", "Now playing · Debrid") else heEn("מתנגן עכשיו", "Now playing")
            Text(playingFrom, color = Color.White.copy(alpha = 0.65f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(track.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 38.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color.White.copy(alpha = 0.85f), fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxWidth(progress).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White))
            }
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(state.positionMs), color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.weight(1f))
                Text(formatTime(state.durationMs), color = Color.White.copy(alpha = 0.7f))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                RoundButton(towards("⏪", "⏩"), 48.dp) { MusicPlayer.seekTo((state.positionMs - 10_000).coerceAtLeast(0)) }
                RoundButton(towards("⏮", "⏭"), 54.dp) { MusicPlayer.previous() }
                RoundButton(
                    when {
                        state.isLoading -> "⏳"
                        state.isPlaying -> "⏸"
                        else -> "▶"
                    },
                    72.dp, main = true, modifier = Modifier.focusRequester(playFocus),
                ) { MusicPlayer.togglePlay() }
                RoundButton(towards("⏭", "⏮"), 54.dp) { MusicPlayer.next() }
                RoundButton(towards("⏩", "⏪"), 48.dp) { MusicPlayer.seekTo(state.positionMs + 10_000) }
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                Pill(if (isLiked) heEn("❤️ אהבתי", "❤️ Liked") else heEn("🤍 אהבתי", "🤍 Like"), filled = false) { MusicLibrary.toggleLike(track) }
                if (state.youtubeId != null) Pill(heEn("🎬 קליפ", "🎬 Video"), filled = true) { clipOpen = true }
                Pill(heEn("🎤 מילים", "🎤 Lyrics"), filled = false) { lyricsOpen = true }
                Pill(heEn("📻 עוד כמו זה", "📻 More like this"), filled = false) {
                    MusicPlayer.startRadio(track) { found ->
                        Toast.makeText(context, if (found) heEn("📻 שירים דומים נוספו לתור", "📻 Similar songs are in the queue") else heEn("לא מצאנו שירים דומים כרגע", "No similar songs found right now"), Toast.LENGTH_SHORT).show()
                    }
                }
                Pill(heEn("📁 לפלייליסט", "📁 To playlist"), filled = false) { actionsFor = track }
                Pill(if (state.shuffle) heEn("🔀 ערבוב: פעיל", "🔀 Shuffle: on") else heEn("🔀 ערבוב", "🔀 Shuffle"), filled = false) { MusicPlayer.toggleShuffle() }
                Pill(if (state.repeatOne) heEn("🔂 חזרה: פעיל", "🔂 Repeat: on") else heEn("🔂 חזרה", "🔂 Repeat"), filled = false) { MusicPlayer.toggleRepeatOne() }
                Pill(if (autoRadio) heEn("♾ שירים דומים בסוף: פעיל", "♾ Similar songs at the end: on") else heEn("♾ שירים דומים בסוף: כבוי", "♾ Similar songs at the end: off"), filled = false) { MusicRadio.setAuto(!autoRadio) }
                track.artistId?.let { id -> Pill("👤 ${track.artist}", filled = false) { onOpenArtist(MusicArtist(id, track.addonBase, track.artist)) } }
                Pill(heEn("⏹ עצירה", "⏹ Stop"), filled = false) { MusicPlayer.stop() }
            }
            state.error?.let { Text(it, color = NuvioTheme.colors.Error) }
        }
    }
    if (state.queue.size > state.index + 1) {
        val first = state.index + 1
        Column {
            SectionTitle(heEn("הבא בתור", "Up next"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items((state.queue.size - first).coerceAtMost(20)) { n ->
                    val t = state.queue.getOrNull(first + n) ?: return@items
                    CoverCard(t.title, t.artist, t.artworkUrl, onLongClick = { actionsFor = t }) {
                        MusicPlayer.jumpTo(first + n)
                        // the chosen song leaves the queue row, so the remote goes to the player it now plays in
                        runCatching { playFocus.requestFocus() }
                    }
                }
            }
        }
    }
    }
}

// ---------------- my playlists ----------------

@Composable
private fun MyPlaylistsRow(onOpen: (MusicUserPlaylist) -> Unit) {
    val playlists by MusicLibrary.playlists.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
            SectionTitle(heEn("הפלייליסטים שלי", "My playlists"))
            Spacer(Modifier.width(14.dp))
            Text(heEn("לחיצה ארוכה על שיר מוסיפה אותו לפלייליסט", "Long-press a song to add it to a playlist"), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextTertiary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Pill(heEn("＋ פלייליסט חדש", "＋ New playlist"), filled = false) { creating = true }
            Pill(if (importBusy) heEn("⏳ מייבא…", "⏳ Importing…") else heEn("▶️ ייבוא מיוטיוב", "▶️ Import from YouTube"), filled = false) {
                if (!importBusy) importing = true
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(playlists, key = { it.id }) { pl ->
                    Pill("📁 ${pl.name} · ${pl.tracks.size}", filled = false) { onOpen(pl) }
                }
            }
        }
    }
    if (creating) NameDialog(heEn("פלייליסט חדש", "New playlist"), "", onDismiss = { creating = false }) { name ->
        MusicLibrary.createPlaylist(name)
        creating = false
    }
    // A public or unlisted YouTube playlist link becomes one of "My playlists" (private ones and Liked need
    // the owner's Google sign-in, which the app does not have).
    if (importing) NameDialog(
        title = heEn("ייבוא פלייליסט מיוטיוב", "Import a YouTube playlist"),
        initial = "",
        placeholder = heEn("קישור לפלייליסט ציבורי או לא רשום", "Link to a public or unlisted playlist"),
        saveLabel = heEn("ייבוא", "Import"),
        onDismiss = { importing = false },
    ) { link ->
        importing = false
        importBusy = true
        scope.launch {
            val result = runCatching { EclipseMusicClient.importYoutubePlaylist(link) }
            importBusy = false
            result.onSuccess { (name, tracks) ->
                val pl = MusicLibrary.createPlaylistWith(name, tracks)
                Toast.makeText(context, heEn("יובא \"${pl.name}\" עם ${pl.tracks.size} שירים", "Imported \"${pl.name}\" with ${pl.tracks.size} songs"), Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(
                    context,
                    heEn("לא הצלחנו לייבא. צריך קישור לפלייליסט ביוטיוב שהוא ציבורי או לא רשום (פרטי ו\"אהבתי\" לא עובדים).", "Could not import. Use a link to a public or unlisted YouTube playlist (private ones and Liked don't work)."),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

@Composable
private fun UserPlaylistPage(id: String, onPlay: (List<MusicTrack>, Int) -> Unit, onDeleted: () -> Unit) {
    val playlists by MusicLibrary.playlists.collectAsState()
    val playlist = playlists.firstOrNull { it.id == id }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (playlist == null) {
        Note(heEn("הפלייליסט נמחק", "Playlist deleted"))
        return
    }
    val player by MusicPlayer.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (playlist.tracks.isNotEmpty()) PlayButtons(playlist.tracks, onPlay)
            Pill(heEn("✏️ שינוי שם", "✏️ Rename"), filled = false) { renaming = true }
            Pill(if (confirmDelete) heEn("🗑 ללחוץ שוב למחיקה", "🗑 Press again to delete") else heEn("🗑 מחיקה", "🗑 Delete"), filled = false) {
                if (confirmDelete) {
                    MusicLibrary.deletePlaylist(id)
                    onDeleted()
                } else confirmDelete = true
            }
        }
        if (playlist.tracks.isEmpty()) Note(heEn("הפלייליסט ריק. לחיצה ארוכה על שיר, ואז \"הוספה לפלייליסט\".", "The playlist is empty. Long-press a song, then \"Add to playlist\"."))
        playlist.tracks.forEachIndexed { i, track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TrackRow(track, playing = player.current?.sameAs(track) == true, sidewaysToBar = false) { onPlay(playlist.tracks, i) }
                }
                Spacer(Modifier.width(10.dp))
                val bar = LocalBarFocus.current
                Pill("✕", filled = false, modifier = if (bar != null) Modifier.focusProperties { end = bar } else Modifier) { MusicLibrary.removeFromPlaylist(id, track) }
            }
        }
    }
    if (renaming) NameDialog(heEn("שינוי שם", "Rename"), playlist.name, onDismiss = { renaming = false }) { name ->
        MusicLibrary.renamePlaylist(id, name)
        renaming = false
    }
}

@Composable
private fun TrackActionsDialog(track: MusicTrack, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val playlists by MusicLibrary.playlists.collectAsState()
    var naming by remember { mutableStateOf(false) }
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    // The dialog opens on a long press of OK, while OK is still held. Its release then landed on the first
    // button ("Play next"), which closed the dialog at once. So OK/Enter only count after a fresh press here.
    var okArmed by remember { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .widthIn(max = 560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(NuvioTheme.colors.BackgroundElevated)
                .onPreviewKeyEvent { e ->
                    if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) {
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) okArmed = true
                        if (!okArmed) return@onPreviewKeyEvent true
                    }
                    false
                }
                // many playlists no longer fall off the bottom of the screen
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = NuvioTheme.colors.TextSecondary)
            Pill(heEn("⏮ יתנגן הבא", "⏭ Play next"), filled = true) { MusicPlayer.playNext(track); toast(heEn("יתנגן הבא", "Plays next")); onDismiss() }
            Pill(heEn("📻 עוד כמו זה", "📻 More like this"), filled = false) {
                MusicPlayer.startRadio(track) { found -> if (!found) toast(heEn("לא מצאנו שירים דומים כרגע", "No similar songs found right now")) }
                onDismiss()
            }
            Pill(heEn("➕ הוספה לתור", "➕ Add to queue"), filled = false) { MusicPlayer.addToQueue(track); toast(heEn("נוסף לתור", "Added to queue")); onDismiss() }
            Pill(if (MusicLibrary.isLiked(track)) heEn("💔 הסרה מאהבתי", "💔 Remove from Liked") else heEn("❤️ אהבתי", "❤️ Liked"), filled = false) { MusicLibrary.toggleLike(track); onDismiss() }
            Text(heEn("הוספה לפלייליסט", "Add to playlist"), color = NuvioTheme.colors.TextTertiary, modifier = Modifier.padding(top = 6.dp))
            playlists.forEach { pl ->
                Pill("📁 ${pl.name} · ${pl.tracks.size}", filled = false) {
                    toast(if (MusicLibrary.addToPlaylist(pl.id, track)) heEn("נוסף ל-${pl.name}", "Added to ${pl.name}") else heEn("כבר נמצא ב-${pl.name}", "Already in ${pl.name}"))
                    onDismiss()
                }
            }
            Pill(heEn("＋ פלייליסט חדש עם השיר", "＋ New playlist with the song"), filled = false) { naming = true }
        }
    }
    if (naming) NameDialog(heEn("פלייליסט חדש", "New playlist"), "", onDismiss = { naming = false }) { name ->
        val pl = MusicLibrary.createPlaylist(name, track)
        toast(heEn("נוצר \"${pl.name}\" עם השיר", "Created \"${pl.name}\" with the song"))
        naming = false
        onDismiss()
    }
}

@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    placeholder: String = heEn("שם הפלייליסט", "Playlist name"),
    saveLabel: String = heEn("שמירה", "Save"),
    imeAction: ImeAction = ImeAction.Done,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    val fieldFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // With the on-screen keyboard closed, the remote's Down went to the text cursor (and the page behind),
        // never to the buttons. So: once the keyboard closes, Save takes the focus.
        val dialogView = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(Unit) {
            var imeWasOpen = false
            while (true) {
                kotlinx.coroutines.delay(250)
                val open = androidx.core.view.ViewCompat.getRootWindowInsets(dialogView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
                if (imeWasOpen && !open && fieldFocused) runCatching { saveFocus.requestFocus() }
                imeWasOpen = open
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.width(520.dp).clip(RoundedCornerShape(16.dp)).background(NuvioTheme.colors.BackgroundElevated).padding(24.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { androidx.compose.material3.Text(placeholder) },
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank()) onSave(name) },
                    onSearch = { if (name.isNotBlank()) onSave(name) },
                ),
                colors = musicFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onFocusChanged { fieldFocused = it.isFocused || it.hasFocus }
                    // the text field keeps Down for itself; the remote needs it to reach the buttons
                    .onPreviewKeyEvent { e ->
                        if (e.key == Key.DirectionDown) {
                            if (e.type == KeyEventType.KeyDown) runCatching { saveFocus.requestFocus() }
                            true
                        } else false
                    },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(saveLabel, filled = true, modifier = Modifier.focusRequester(saveFocus)) { if (name.isNotBlank()) onSave(name) }
                Pill(heEn("ביטול", "Cancel"), filled = false, onClick = onDismiss)
            }
        }
    }
}

// ---------------- pieces ----------------

/** The app theme is dark; the default text field drew dark text on the dark dialog. */
@Composable
private fun musicFieldColors() = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
    focusedTextColor = NuvioTheme.colors.TextPrimary,
    unfocusedTextColor = NuvioTheme.colors.TextPrimary,
    cursorColor = MusicPink,
    focusedBorderColor = MusicPink,
    unfocusedBorderColor = NuvioTheme.colors.TextTertiary,
    focusedPlaceholderColor = NuvioTheme.colors.TextTertiary,
    unfocusedPlaceholderColor = NuvioTheme.colors.TextTertiary,
)

@Composable
private fun TrackColumn(tracks: List<MusicTrack>, onPlay: (List<MusicTrack>, Int) -> Unit) {
    val player by MusicPlayer.state.collectAsState()
    val current = player.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tracks.forEachIndexed { i, track ->
            TrackRow(track, playing = current != null && current.sameAs(track)) { onPlay(tracks, i) }
        }
    }
}

@Composable
private fun TrackRow(track: MusicTrack, playing: Boolean, sidewaysToBar: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val bar = LocalBarFocus.current
    Card(
        onClick = onClick,
        // long press: play next, queue, playlist, like
        onLongClick = { actionsFor = track },
        // in a long list the bar below is many presses down: sideways goes straight to it
        modifier = Modifier.fillMaxWidth().then(if (sidewaysToBar && bar != null) Modifier.focusProperties { end = bar } else Modifier),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, focusedContainerColor = NuvioTheme.colors.FocusBackground),
        border = focusBorder(shape),
        scale = CardDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
            Artwork(track.artworkUrl, Modifier.size(52.dp), RoundedCornerShape(8.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    (if (playing) "♫ " else "") + track.title,
                    color = if (playing) MusicPink else NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(track.artist, color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (track.durationSec > 0) Text(formatTime(track.durationSec * 1000L), color = NuvioTheme.colors.TextTertiary)
        }
    }
}

@Composable
internal fun CoverCard(
    title: String,
    subtitle: String,
    artwork: String?,
    rank: Int? = null,
    round: Boolean = false,
    // songs on the home shelves: long press opens play next / queue / playlist, like in a song list
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(12.dp)
    Column(Modifier.width(170.dp)) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier.size(170.dp),
            shape = CardDefaults.shape(shape),
            border = focusBorder(shape),
            scale = CardDefaults.scale(focusedScale = 1.06f),
        ) {
            Box(Modifier.fillMaxSize()) {
                Artwork(artwork, Modifier.fillMaxSize(), shape)
                if (rank != null) {
                    Text(
                        "$rank",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (round) TextAlign.Center else TextAlign.Start, modifier = Modifier.fillMaxWidth())
        if (subtitle.isNotBlank()) {
            Text(subtitle, color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun Artwork(url: String?, modifier: Modifier, shape: Shape) {
    Box(modifier.clip(shape).background(NuvioTheme.colors.SurfaceVariant), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.MusicNote, contentDescription = null, tint = NuvioTheme.colors.TextTertiary)
        if (!url.isNullOrBlank()) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun Pill(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (filled) MusicPink else NuvioTheme.colors.BackgroundCard,
            contentColor = if (filled) Color.White else NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary, fontWeight = FontWeight.Bold)
}

@Composable
internal fun Note(text: String) {
    Text(text, color = NuvioTheme.colors.TextSecondary, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
internal fun focusBorder(shape: Shape) = CardDefaults.border(
    border = Border(border = BorderStroke(0.dp, Color.Transparent), shape = shape),
    focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
)

internal fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val s = total % 60
    val m = total / 60
    val seconds = s.toString().padStart(2, '0')
    return if (m < 60) "$m:$seconds" else "${m / 60}:${(m % 60).toString().padStart(2, '0')}:$seconds"
}

/** The 🎵 side menu entry (hidden in kids profiles and when the profile turned it off). */
@Composable
fun rememberMusicMenuItem(
    currentRoute: String?,
    navController: androidx.navigation.NavHostController,
): com.nuvio.tv.DrawerItem? {
    val kids = com.nuvio.tv.shonti.rememberActiveIsKids()
    val shown = com.nuvio.tv.shonti.rememberMenuTabShown(com.nuvio.tv.shonti.ShontiMenuTabs.MUSIC)
    val enabled = !kids && shown
    LaunchedEffect(enabled, currentRoute) {
        if (!enabled && currentRoute == MUSIC_ROUTE) {
            navController.navigate(com.nuvio.tv.ui.navigation.Screen.Home.route) {
                popUpTo(navController.graph.startDestinationId) { saveState = false }
                launchSingleTop = true
            }
        }
    }
    val label = androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.shonti_music_title)
    return remember(enabled, label) {
        if (enabled) com.nuvio.tv.DrawerItem(route = MUSIC_ROUTE, label = label, icon = Icons.Default.MusicNote) else null
    }
}
