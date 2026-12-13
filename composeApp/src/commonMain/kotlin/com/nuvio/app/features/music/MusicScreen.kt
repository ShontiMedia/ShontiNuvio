@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.app.features.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.launch

/** One page inside the music screen; the screen keeps a small back stack of these. */
private sealed interface MusicPage {
    data object Home : MusicPage
    data class Search(val query: String) : MusicPage
    data class Album(val album: MusicAlbum) : MusicPage
    data class Artist(val artist: MusicArtist) : MusicPage
    data class Tracks(val title: String, val tracks: List<MusicTrack>) : MusicPage
    data class Playlist(val id: String) : MusicPage
    data object Addons : MusicPage
    data object NowPlaying : MusicPage
}

private val MusicPink = Color(0xFFE5446D)

/** The song the "add to playlist" picker is open for (one picker for the whole screen). */
private var playlistPickFor by mutableStateOf<MusicTrack?>(null)

/**
 * ShontiNuvio "מוזיקה": music from music add-ons in the Eclipse format. Our "Shonti Music" add-on comes
 * preinstalled (Israeli + world charts, search of any song / artist / album); more add-ons can be added by
 * link. Songs keep playing in the background (notification / lock screen) when the screen is left.
 */
@Composable
fun MusicScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stack = remember { mutableStateListOf<MusicPage>(MusicPage.Home) }
    val page = stack.last()
    val goBack: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onBack() }
    val open: (MusicPage) -> Unit = { stack.add(it) }
    PlatformBackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

    val player by MusicPlayer.state.collectAsState()
    LaunchedEffect(Unit) { MusicLibrary.refreshManifests() }

    val playTracks: (List<MusicTrack>, Int) -> Unit = { tracks, index ->
        MusicPlayer.playQueue(tracks, index)
    }
    val openAlbum: (MusicAlbum) -> Unit = { open(MusicPage.Album(it)) }
    val openArtist: (MusicArtist) -> Unit = { open(MusicPage.Artist(it)) }

    val title = when (page) {
        MusicPage.Home -> "מוזיקה"
        is MusicPage.Search -> "\"${page.query}\""
        is MusicPage.Album -> page.album.title
        is MusicPage.Artist -> page.artist.name
        is MusicPage.Tracks -> page.title
        is MusicPage.Playlist -> MusicLibrary.playlist(page.id)?.name ?: "פלייליסט"
        MusicPage.Addons -> "תוספי מוזיקה"
        MusicPage.NowPlaying -> "מתנגן עכשיו"
    }

    Box(modifier = modifier.fillMaxSize()) {
        NuvioScreen(modifier = Modifier.fillMaxSize()) {
            stickyHeader(key = "music_header") {
                NuvioScreenHeader(title = title, onBack = goBack) {
                    if (page == MusicPage.Home) {
                        NuvioIconActionButton(
                            icon = Icons.Rounded.Extension,
                            contentDescription = "תוספי מוזיקה",
                            onClick = { open(MusicPage.Addons) },
                        )
                    }
                }
            }
            when (page) {
                MusicPage.Home -> homePage(
                    onSearch = { open(MusicPage.Search(it)) },
                    onPlay = playTracks,
                    onOpenAlbum = openAlbum,
                    onOpenList = { t, list -> open(MusicPage.Tracks(t, list)) },
                    onOpenPlaylist = { open(MusicPage.Playlist(it.id)) },
                )
                is MusicPage.Playlist -> item(key = "playlist_${page.id}") {
                    UserPlaylistPage(page.id, onPlay = playTracks, onDeleted = goBack)
                }
                is MusicPage.Search -> item(key = "search_${page.query}") {
                    SearchResults(page.query, onPlay = playTracks, onOpenAlbum = openAlbum, onOpenArtist = openArtist)
                }
                is MusicPage.Album -> item(key = "album_${page.album.addonBase}_${page.album.id}") {
                    AlbumPage(page.album, onPlay = playTracks, onOpenArtist = openArtist)
                }
                is MusicPage.Artist -> item(key = "artist_${page.artist.addonBase}_${page.artist.id}") {
                    ArtistPage(page.artist, onPlay = playTracks, onOpenAlbum = openAlbum)
                }
                is MusicPage.Tracks -> item(key = "tracks_${page.title}") {
                    TrackListPage(page.tracks, onPlay = playTracks)
                }
                MusicPage.Addons -> item(key = "addons") { AddonsPage() }
                MusicPage.NowPlaying -> item(key = "now") {
                    NowPlayingPage(player, onOpenArtist = openArtist)
                }
            }
            // room for the mini player
            item(key = "bottom_space") { Spacer(Modifier.height(if (player.current != null) 84.dp else 8.dp)) }
        }
        if (player.current != null && page != MusicPage.NowPlaying) {
            MiniPlayer(
                state = player,
                onOpen = { open(MusicPage.NowPlaying) },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            )
        }
    }
    playlistPickFor?.let { track -> PlaylistPicker(track, onDismiss = { playlistPickFor = null }) }
    if (clipOpen) MusicClip(player)
}

/** The song's clip (its YouTube video), like Spotify's music videos. Closing it carries on with sound only. */
private var clipOpen by mutableStateOf(false)

@Composable
private fun MusicClip(state: MusicPlayerState) {
    val track = state.current
    if (track == null) {
        clipOpen = false
        return
    }
    var source by remember(track.id) { mutableStateOf<com.nuvio.app.features.trailer.TrailerPlaybackSource?>(null) }
    var error by remember(track.id) { mutableStateOf<String?>(null) }
    var startAt by remember(track.id) { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(track.id) {
        val clip = runCatching { MusicPlayer.clipSource() }.getOrNull()
        if (clip == null) {
            error = "אין קליפ לשיר הזה"
            return@LaunchedEffect
        }
        startAt = MusicPlayer.pauseForClip()
        source = clip
    }
    com.nuvio.app.features.details.components.TrailerPlayerPopup(
        visible = true,
        trailerTitle = track.artist,
        trailerType = "🎬 קליפ",
        contentTitle = track.title,
        playbackSource = source,
        isLoading = source == null && error == null,
        errorMessage = error,
        onDismiss = { clipOpen = false },
        startPositionMs = startAt,
        onClosed = { position -> if (source != null) MusicPlayer.resumeAfterClip(position) },
    )
}

// ---------------- home ----------------

private fun LazyListScope.homePage(
    onSearch: (String) -> Unit,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onOpenList: (String, List<MusicTrack>) -> Unit,
    onOpenPlaylist: (MusicUserPlaylist) -> Unit,
) {
    item(key = "search_box") { SearchBox(onSearch) }
    item(key = "mine") { MyMusicRow(onPlay = onPlay, onOpenList = onOpenList) }
    item(key = "my_playlists") { MyPlaylistsRow(onOpenPlaylist) }
    item(key = "shelves") { Shelves(onPlay = onPlay, onOpenAlbum = onOpenAlbum, onOpenList = onOpenList) }
}

@Composable
private fun SearchBox(onSearch: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("חיפוש שיר, זמר או אלבום") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { if (text.isNotBlank()) onSearch(text.trim()) }),
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun MyMusicRow(
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenList: (String, List<MusicTrack>) -> Unit,
) {
    val liked by MusicLibrary.liked.collectAsState()
    val recent by MusicLibrary.recent.collectAsState()
    if (liked.isEmpty() && recent.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (liked.isNotEmpty()) {
            QuickCard("❤️ אהבתי", "${liked.size} שירים", Modifier.weight(1f)) { onOpenList("אהבתי", liked) }
        }
        if (recent.isNotEmpty()) {
            QuickCard("🕘 שמעתי לאחרונה", "${recent.size} שירים", Modifier.weight(1f)) { onOpenList("שמעתי לאחרונה", recent) }
        }
    }
}

@Composable
private fun QuickCard(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.colors.surfaceCard)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Text(title, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(subtitle, color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Shelves(
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
    onOpenList: (String, List<MusicTrack>) -> Unit,
) {
    val addons by MusicLibrary.addons.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    val shelves by produceState<List<MusicShelf>?>(null, addons, reload) {
        value = null
        value = runCatching { MusicLibrary.shelves() }.getOrDefault(emptyList())
    }
    val list = shelves
    when {
        list == null -> Loading()
        list.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Note("לא הצלחנו לטעון מוזיקה. בדקו את החיבור לאינטרנט.")
            Text(
                "↻ נסו שוב",
                color = MusicPink,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { reload++ }.padding(8.dp),
            )
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            list.forEach { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        SectionTitle(shelf.title, Modifier.weight(1f))
                        if (shelf.tracks.isNotEmpty()) {
                            Text(
                                "הכל",
                                color = MusicPink,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenList(shelf.title, shelf.tracks) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (shelf.tracks.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(shelf.tracks.take(30), key = { i, t -> "${i}_${t.id}" }) { i, track ->
                                CoverCard(
                                    title = track.title,
                                    subtitle = track.artist,
                                    artwork = track.artworkUrl,
                                    rank = if (shelf.key.contains("top-")) i + 1 else null,
                                ) { onPlay(shelf.tracks, i) }
                            }
                        }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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

// ---------------- search ----------------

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
        r == null -> Loading()
        r.isEmpty -> Note("לא נמצא כלום עבור \"$query\"")
        else -> Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (r.artists.isNotEmpty()) {
                SectionTitle("זמרים")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(r.artists.take(20), key = { "${it.addonBase}_${it.id}" }) { artist ->
                        ArtistBubble(artist) { onOpenArtist(artist) }
                    }
                }
            }
            if (r.tracks.isNotEmpty()) {
                SectionTitle("שירים")
                TrackColumn(r.tracks, onPlay = onPlay)
            }
            if (r.albums.isNotEmpty()) {
                SectionTitle("אלבומים")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(r.albums.take(20), key = { "${it.addonBase}_${it.id}" }) { album ->
                        CoverCard(album.title, album.artist, album.artworkUrl) { onOpenAlbum(album) }
                    }
                }
            }
            if (r.playlists.isNotEmpty()) {
                SectionTitle("פלייליסטים")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(r.playlists.take(20), key = { "${it.addonBase}_${it.id}" }) { list ->
                        CoverCard(list.title, list.artist, list.artworkUrl) { onOpenAlbum(list) }
                    }
                }
            }
        }
    }
}

// ---------------- album / artist / list ----------------

@Composable
private fun AlbumPage(
    album: MusicAlbum,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenArtist: (MusicArtist) -> Unit,
) {
    val tracks by produceState<List<MusicTrack>?>(null, album) {
        value = runCatching { EclipseMusicClient.albumTracks(album) }.getOrDefault(emptyList())
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(album.artworkUrl, Modifier.size(128.dp), corner = 12)
            Column(Modifier.weight(1f)) {
                Text(album.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.nuvio.colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (album.artist.isNotBlank()) {
                    Text(album.artist, color = MaterialTheme.nuvio.colors.textSecondary)
                }
                Text(
                    listOfNotNull(if (album.isPlaylist) "פלייליסט" else "אלבום", album.year, tracks?.size?.let { "$it שירים" })
                        .joinToString(" · "),
                    color = MaterialTheme.nuvio.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val list = tracks
        when {
            list == null -> Loading()
            list.isEmpty() -> Note("אין שירים לנגן כאן")
            else -> {
                PlayButtons(list, onPlay)
                TrackColumn(list, onPlay = onPlay, showArtwork = album.isPlaylist)
            }
        }
    }
}

@Composable
private fun ArtistPage(
    artist: MusicArtist,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    onOpenAlbum: (MusicAlbum) -> Unit,
) {
    val page by produceState<MusicArtistPage?>(null, artist) {
        value = runCatching { EclipseMusicClient.artist(artist) }.getOrDefault(MusicArtistPage(artist, emptyList(), emptyList()))
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Artwork(page?.artist?.artworkUrl ?: artist.artworkUrl, Modifier.size(140.dp), corner = 70)
        }
        val p = page
        when {
            p == null -> Loading()
            p.topTracks.isEmpty() && p.albums.isEmpty() -> Note("אין שירים לזמר הזה")
            else -> {
                if (p.topTracks.isNotEmpty()) {
                    PlayButtons(p.topTracks, onPlay)
                    SectionTitle("השירים המובילים")
                    TrackColumn(p.topTracks, onPlay = onPlay)
                }
                if (p.albums.isNotEmpty()) {
                    SectionTitle("אלבומים")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(p.albums, key = { "${it.addonBase}_${it.id}" }) { album ->
                            CoverCard(album.title, album.year ?: "", album.artworkUrl) { onOpenAlbum(album) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackListPage(tracks: List<MusicTrack>, onPlay: (List<MusicTrack>, Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (tracks.isEmpty()) {
            Note("אין כאן שירים עדיין")
        } else {
            PlayButtons(tracks, onPlay)
            TrackColumn(tracks, onPlay = onPlay)
        }
    }
}

@Composable
private fun PlayButtons(tracks: List<MusicTrack>, onPlay: (List<MusicTrack>, Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill("▶ ניגון", filled = true) { onPlay(tracks, 0) }
        Pill("🔀 ערבוב", filled = false) { MusicPlayer.playQueue(tracks, (tracks.indices).random(), shuffle = true) }
    }
}

// ---------------- add-ons ----------------

@Composable
private fun AddonsPage() {
    val addons by MusicLibrary.addons.collectAsState()
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val tokens = MaterialTheme.nuvio
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Note("תוספי מוזיקה בפורמט Eclipse. \"Shonti Music\" מותקן מראש: מצעדים ישראליים ועולמיים וחיפוש של כל שיר. אפשר להוסיף עוד תוספים בקישור.")
        addons.forEach { addon ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tokens.colors.surfaceCard).padding(12.dp),
            ) {
                Artwork(addon.icon, Modifier.size(44.dp), corner = 10)
                Column(Modifier.weight(1f)) {
                    Text(addon.name, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        if (addon.builtIn) "מובנה · ${addon.catalogs.size} שורות" else addon.baseUrl,
                        color = tokens.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = addon.enabled, onCheckedChange = { MusicLibrary.setEnabled(addon, it) })
                if (!addon.builtIn) {
                    IconButton(onClick = { MusicLibrary.removeAddon(addon) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "הסרה", tint = tokens.colors.textSecondary)
                    }
                }
            }
        }
        SectionTitle("הוספת תוסף")
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("https://…/manifest.json") },
            shape = RoundedCornerShape(14.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(if (busy) "מוסיף…" else "＋ הוספה", filled = true) {
                if (busy || url.isBlank()) return@Pill
                busy = true
                scope.launch {
                    MusicLibrary.addAddon(url.trim())
                        .onSuccess {
                            NuvioToastController.show("נוסף: ${it.name}")
                            url = ""
                        }
                        .onFailure { NuvioToastController.show("לא הצלחנו להוסיף: ${it.message ?: "קישור לא תקין"}") }
                    busy = false
                }
            }
        }
    }
}

// ---------------- now playing ----------------

@Composable
private fun NowPlayingPage(state: MusicPlayerState, onOpenArtist: (MusicArtist) -> Unit) {
    val track = state.current
    val tokens = MaterialTheme.nuvio
    if (track == null) {
        Note("שום דבר לא מתנגן כרגע")
        return
    }
    val liked by MusicLibrary.liked.collectAsState()
    val isLiked = liked.any { it.sameAs(track) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(track.artworkUrl, Modifier.fillMaxWidth(0.82f).aspectRatio(1f), corner = 18)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(track.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    color = tokens.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    track.artist,
                    color = tokens.colors.textSecondary,
                    modifier = Modifier.clickable(enabled = track.artistId != null) {
                        track.artistId?.let { onOpenArtist(MusicArtist(it, track.addonBase, track.artist)) }
                    },
                )
            }
            if (state.youtubeId != null) {
                IconButton(onClick = { clipOpen = true }) {
                    Icon(Icons.Rounded.OndemandVideo, "קליפ", tint = MusicPink)
                }
            }
            IconButton(onClick = { playlistPickFor = track }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "הוספה לפלייליסט", tint = tokens.colors.textSecondary)
            }
            IconButton(onClick = { MusicLibrary.toggleLike(track) }) {
                Icon(
                    if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "אהבתי",
                    tint = if (isLiked) MusicPink else tokens.colors.textSecondary,
                )
            }
        }
        val duration = state.durationMs.coerceAtLeast(1)
        var dragging by remember { mutableStateOf<Float?>(null) }
        Column(Modifier.fillMaxWidth()) {
            Slider(
                value = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { MusicPlayer.seekTo((it * duration).toLong()) }
                    dragging = null
                },
                enabled = !state.isLoading,
                colors = SliderDefaults.colors(thumbColor = MusicPink, activeTrackColor = MusicPink),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(state.positionMs), color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(formatTime(state.durationMs), color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = MusicPlayer::toggleShuffle) {
                Icon(Icons.Rounded.Shuffle, "ערבוב", tint = if (state.shuffle) MusicPink else tokens.colors.textSecondary)
            }
            IconButton(onClick = MusicPlayer::previous) {
                Icon(Icons.Rounded.SkipPrevious, "הקודם", tint = tokens.colors.textPrimary, modifier = Modifier.size(34.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(68.dp).clip(CircleShape).background(MusicPink).clickable(onClick = MusicPlayer::togglePlay),
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
                } else {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "ניגון", tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
            IconButton(onClick = MusicPlayer::next) {
                Icon(Icons.Rounded.SkipNext, "הבא", tint = tokens.colors.textPrimary, modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = MusicPlayer::toggleRepeatOne) {
                Icon(Icons.Rounded.RepeatOne, "חזרה על השיר", tint = if (state.repeatOne) MusicPink else tokens.colors.textSecondary)
            }
        }
        state.error?.let { Text(it, color = tokens.colors.danger, style = MaterialTheme.typography.bodySmall) }
        if (state.queue.size > 1) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = tokens.colors.textMuted)
                Spacer(Modifier.width(6.dp))
                SectionTitle("בהמשך")
            }
            val upcoming = state.queue.withIndex().drop(state.index + 1).take(50)
            Column(Modifier.fillMaxWidth()) {
                upcoming.forEach { (i, t) ->
                    TrackRow(t, number = null, showArtwork = true, playing = false) { MusicPlayer.jumpTo(i) }
                }
            }
        }
    }
}

@Composable
private fun MiniPlayer(state: MusicPlayerState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val track = state.current ?: return
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(tokens.colors.surfaceElevated)
            .clickable(onClick = onOpen),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
        ) {
            Artwork(track.artworkUrl, Modifier.size(44.dp), corner = 8)
            Column(Modifier.weight(1f)) {
                Text(track.title, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    state.error ?: track.artist,
                    color = if (state.error != null) tokens.colors.danger else tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.isLoading) {
                CircularProgressIndicator(color = MusicPink, strokeWidth = 2.dp, modifier = Modifier.size(24.dp).padding(2.dp))
                Spacer(Modifier.width(12.dp))
            } else {
                IconButton(onClick = MusicPlayer::togglePlay) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "ניגון", tint = tokens.colors.textPrimary)
                }
            }
            IconButton(onClick = MusicPlayer::next, enabled = state.hasNext) {
                Icon(Icons.Rounded.SkipNext, "הבא", tint = tokens.colors.textPrimary)
            }
            IconButton(onClick = MusicPlayer::stop) {
                Icon(Icons.Rounded.ExpandMore, "סגירה", tint = tokens.colors.textMuted)
            }
        }
        val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(2.dp).background(tokens.colors.borderSubtle)) {
            Box(Modifier.fillMaxWidth(progress).height(2.dp).background(MusicPink))
        }
    }
}

// ---------------- my playlists ----------------

@Composable
private fun MyPlaylistsRow(onOpen: (MusicUserPlaylist) -> Unit) {
    val playlists by MusicLibrary.playlists.collectAsState()
    var creating by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("הפלייליסטים שלי")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "new") {
                QuickCard("＋ פלייליסט חדש", "יצירה", Modifier.width(150.dp)) { creating = true }
            }
            items(playlists, key = { it.id }) { pl ->
                QuickCard("📁 ${pl.name}", "${pl.tracks.size} שירים", Modifier.width(150.dp)) { onOpen(pl) }
            }
        }
    }
    if (creating) {
        NameDialog(title = "פלייליסט חדש", initial = "", onDismiss = { creating = false }) { name ->
            MusicLibrary.createPlaylist(name)
            creating = false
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
        Note("הפלייליסט נמחק")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("✏️ שינוי שם", filled = false) { renaming = true }
            Pill("🗑 מחיקה", filled = false) { confirmDelete = true }
        }
        if (playlist.tracks.isEmpty()) {
            Note("הפלייליסט ריק. ליד כל שיר יש ＋ ואז \"הוספה לפלייליסט\".")
        } else {
            PlayButtons(playlist.tracks, onPlay)
            val player by MusicPlayer.state.collectAsState()
            Column(Modifier.fillMaxWidth()) {
                playlist.tracks.forEachIndexed { i, track ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            TrackRow(track, number = null, showArtwork = true, playing = player.current?.sameAs(track) == true) { onPlay(playlist.tracks, i) }
                        }
                        IconButton(onClick = { MusicLibrary.removeFromPlaylist(id, track) }) {
                            Icon(Icons.Rounded.DeleteOutline, "הסרה מהפלייליסט", tint = MaterialTheme.nuvio.colors.textMuted)
                        }
                    }
                }
            }
        }
    }
    if (renaming) {
        NameDialog(title = "שינוי שם", initial = playlist.name, onDismiss = { renaming = false }) { name ->
            MusicLibrary.renamePlaylist(id, name)
            renaming = false
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("למחוק את \"${playlist.name}\"?") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; MusicLibrary.deletePlaylist(id); onDeleted() }) { Text("מחיקה") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("ביטול") } },
        )
    }
}

@Composable
private fun PlaylistPicker(track: MusicTrack, onDismiss: () -> Unit) {
    val playlists by MusicLibrary.playlists.collectAsState()
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("הוספה לפלייליסט") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(track.title, color = MaterialTheme.nuvio.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                playlists.forEach { pl ->
                    Text(
                        "📁 ${pl.name} (${pl.tracks.size})",
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                            val added = MusicLibrary.addToPlaylist(pl.id, track)
                            NuvioToastController.show(if (added) "נוסף ל-${pl.name}" else "כבר נמצא ב-${pl.name}")
                            onDismiss()
                        }.padding(vertical = 10.dp, horizontal = 4.dp),
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text("שם לפלייליסט חדש") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val pl = MusicLibrary.createPlaylist(name, track)
                NuvioToastController.show("נוצר \"${pl.name}\" עם השיר")
                onDismiss()
            }) { Text("יצירה והוספה") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, placeholder = { Text("שם הפלייליסט") })
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name) }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

// ---------------- pieces ----------------

@Composable
private fun TrackColumn(tracks: List<MusicTrack>, onPlay: (List<MusicTrack>, Int) -> Unit, showArtwork: Boolean = true) {
    val player by MusicPlayer.state.collectAsState()
    val current = player.current
    Column(Modifier.fillMaxWidth()) {
        tracks.forEachIndexed { i, track ->
            TrackRow(
                track = track,
                number = if (showArtwork) null else i + 1,
                showArtwork = showArtwork,
                playing = current != null && current.sameAs(track),
            ) { onPlay(tracks, i) }
        }
    }
}

@Composable
private fun TrackRow(track: MusicTrack, number: Int?, showArtwork: Boolean, playing: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    var menu by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        if (showArtwork) {
            Artwork(track.artworkUrl, Modifier.size(48.dp), corner = 8)
        } else {
            Text("${number ?: ""}", color = tokens.colors.textMuted, textAlign = TextAlign.Center, modifier = Modifier.width(28.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = if (playing) MusicPink else tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(track.artist.ifBlank { null }, track.durationSec.takeIf { it > 0 }?.let { formatTime(it * 1000L) }).joinToString(" · "),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (menu) {
            IconButton(onClick = { MusicPlayer.playNext(track); NuvioToastController.show("יתנגן הבא"); menu = false }) {
                Icon(Icons.Rounded.SkipNext, "יתנגן הבא", tint = tokens.colors.textSecondary)
            }
            IconButton(onClick = { MusicPlayer.addToQueue(track); NuvioToastController.show("נוסף לתור"); menu = false }) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, "הוספה לתור", tint = tokens.colors.textSecondary)
            }
            IconButton(onClick = { playlistPickFor = track; menu = false }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "הוספה לפלייליסט", tint = tokens.colors.textSecondary)
            }
            IconButton(onClick = { MusicLibrary.toggleLike(track); menu = false }) {
                Icon(
                    if (MusicLibrary.isLiked(track)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    "אהבתי",
                    tint = MusicPink,
                )
            }
        } else {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Rounded.Add, "עוד", tint = tokens.colors.textMuted)
            }
        }
    }
}

@Composable
private fun CoverCard(title: String, subtitle: String, artwork: String?, rank: Int? = null, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.width(132.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Artwork(artwork, Modifier.size(132.dp), corner = 12)
            if (rank != null) {
                Text(
                    "$rank",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        Text(title, color = tokens.colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(subtitle, color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ArtistBubble(artist: MusicArtist, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(96.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
    ) {
        Artwork(artist.artworkUrl, Modifier.size(88.dp), corner = 44)
        Text(artist.name, color = MaterialTheme.nuvio.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Artwork(url: String?, modifier: Modifier, corner: Int) {
    val tokens = MaterialTheme.nuvio
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clip(RoundedCornerShape(corner.dp)).background(tokens.colors.surfaceCard),
    ) {
        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = tokens.colors.textMuted)
        if (!url.isNullOrBlank()) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Pill(text: String, filled: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Text(
        text,
        color = if (filled) Color.White else tokens.colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) MusicPink else tokens.colors.surfaceCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.nuvio.colors.textPrimary)
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.nuvio.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MusicPink)
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val s = total % 60
    return "${total / 60}:${if (s < 10) "0" else ""}$s"
}
