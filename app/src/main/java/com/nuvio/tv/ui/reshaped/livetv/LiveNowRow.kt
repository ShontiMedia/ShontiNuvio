@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.reshaped.livetv

import android.content.Context
import android.media.AudioManager
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.reshaped.livetv.LiveNowEntry
import com.nuvio.tv.reshaped.livetv.LiveNowStore
import com.nuvio.tv.reshaped.livetv.LiveTvClock
import com.nuvio.tv.reshaped.livetv.LiveTvDevice
import com.nuvio.tv.reshaped.livetv.LiveTvLauncherRecents
import com.nuvio.tv.reshaped.livetv.LiveTvPreferences
import com.nuvio.tv.reshaped.livetv.rememberLiveTvPreviewSoundEnabled
import com.nuvio.tv.reshaped.livetv.rememberLiveTvPreviewsEnabled
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/** The "Live now" row's key in the Home pages. */
internal const val LIVE_NOW_ROW_KEY = "shonti_live_now"
/** What the pages save as the focused row's index: below the billboard's -2, so no other row takes it for its own. */
internal const val LIVE_NOW_ROW_INDEX = -3
internal val LiveNowCardWidth = 248.dp
internal val LiveNowCardHeight = 132.dp

/** How long focus rests on a card before its channel plays: moving along the row opens no streams. */
private const val HOME_PREVIEW_DELAY_MS = 1_000L
/** A TV left on Home must not stream all night. */
private const val HOME_PREVIEW_MAX_MS = 5L * 60 * 1000
private const val REFRESH_FIRST_MS = 20_000L
private const val REFRESH_CHECK_MS = 10L * 60 * 1000
private val PanelPictureHeight = 220.dp

/**
 * Keeps Home's "Live now" row current while Home is on screen. Hidden in kids profiles (which have
 * no Live TV), with Live TV off, and with the row's own switch off.
 */
@Composable
internal fun LiveNowKeeper(profileId: Int, isKids: Boolean) {
    val context = LocalContext.current
    remember(context) { LiveTvPreferences.ensureLoaded(context) }
    val on by remember(context) { LiveNowStore.enabled(context) }.collectAsState()
    val liveTvOn by LiveTvPreferences.enabled.collectAsState()
    val shownFor = profileId.takeIf { on && liveTvOn && !isKids }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(shownFor, lifecycleOwner) {
        LiveTvClock.followDeviceHourFormat(context)
        LiveNowStore.show(context, shownFor)
        if (shownFor == null) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                LiveNowStore.tick()
                delay(60_000L - LiveTvClock.nowEpochMs() % 60_000L)
            }
        }
    }
    LaunchedEffect(shownFor, lifecycleOwner, "refresh") {
        if (shownFor == null) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // After Home's own loading has settled.
            delay(REFRESH_FIRST_MS)
            while (true) {
                LiveNowStore.refreshIfStale(context, shownFor)
                delay(REFRESH_CHECK_MS)
            }
        }
    }
}

/** Plays [entry]'s channel through Live TV; Back from it returns to Home. */
internal fun openLiveNow(entry: LiveNowEntry) {
    LiveTvLauncherRecents.playFromHome(entry.channel.streamUrl)
}

/** How many frames the row tries to put the focus back on a channel. */
private const val RESTORE_ATTEMPTS = 30

/** For how many frames the channel must keep the focus before the row stops guarding it. */
private const val RESTORE_SETTLED = 5

/** Where the channel at [url] stands in the row now; its old place, [fallbackIndex], when it left the row. */
internal fun liveNowIndexOf(entries: List<LiveNowEntry>, url: String?, fallbackIndex: Int): Int =
    entries.indexOfFirst { it.channel.streamUrl == url }.takeIf { it >= 0 }
        ?: fallbackIndex.coerceIn(0, entries.lastIndex.coerceAtLeast(0))

/**
 * The row for Home pages made of plain rows. With [largePicture] the focused channel plays in a big
 * picture over the cards, beside what is on; otherwise it plays inside its own card.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveNowRow(
    entries: List<LiveNowEntry>,
    startPadding: Dp,
    largePicture: Boolean,
    modifier: Modifier = Modifier,
    rowFocusRequester: FocusRequester = remember { FocusRequester() },
    /** Puts the focus back on this card once, when the page comes back to it; below 0 for none. */
    restoreIndex: Int = -1,
    onFocused: (Int) -> Unit = {},
) {
    if (entries.isEmpty()) return
    val clock = rememberLiveTvMinuteClock()
    val canPlay = rememberLiveNowPreviewAllowed()
    val preview = if (canPlay) rememberLiveTvPreviewPlayer() else null
    var hasFocus by remember { mutableStateOf(false) }
    // The channel, not its place: a channel just watched moves to the front of the row.
    val focusedUrl = rememberSaveable { mutableStateOf(entries.getOrNull(restoreIndex)?.channel?.streamUrl) }
    val focusedIndex = liveNowIndexOf(entries, focusedUrl.value, restoreIndex)
    val focused = entries[focusedIndex]
    val listState = remember { LazyListState(firstVisibleItemIndex = focusedIndex) }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    // The channel the page is coming back to, until it holds the focus. A card the focus touches on the way
    // (the page's own restorer goes by place) is not the viewer's choice.
    var restoringUrl by remember { mutableStateOf(focused.channel.streamUrl.takeIf { restoreIndex >= 0 }) }
    var touchedUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val target = restoringUrl ?: return@LaunchedEffect
        var settled = 0
        for (attempt in 0 until RESTORE_ATTEMPTS) {
            withFrameNanos { }
            if (hasFocus && touchedUrl == target) {
                // Held for a few frames: the page may still ask for the focus itself.
                if (++settled == RESTORE_SETTLED) break
            } else {
                settled = 0
                runCatching { requesters[target]?.requestFocus() }
            }
        }
        restoringUrl = null
        if (settled == RESTORE_SETTLED) return@LaunchedEffect
        // It never took the focus: the card that did is the one to remember.
        if (hasFocus) touchedUrl?.let { url ->
            focusedUrl.value = url
            onFocused(liveNowIndexOf(entries, url, 0))
        }
    }
    // The row's order changed under the focused card: it stays in view.
    LaunchedEffect(focusedIndex) {
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == focusedIndex }) listState.scrollToItem(focusedIndex)
    }
    // Home pages turn focus' bring-into-view off (they move their rows themselves): this row scrolls itself.
    val edgePx = with(LocalDensity.current) { startPadding.toPx() }
    val rowSpec = remember(edgePx) { keepCardInViewSpec(edgePx) }

    Column(modifier = modifier.fillMaxWidth().onFocusChanged { hasFocus = it.hasFocus }) {
        Text(
            text = stringResource(R.string.shonti_live_now_row_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(start = startPadding, bottom = 14.dp),
        )
        if (largePicture && preview != null) {
            AnimatedVisibility(
                visible = hasFocus,
                enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
            ) {
                LiveNowPanel(focused, preview, playing = hasFocus, clock, Modifier.padding(start = startPadding, end = startPadding, bottom = 16.dp))
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = startPadding),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(rowFocusRequester)
                    .focusProperties {
                        onEnter = { requesters[focused.channel.streamUrl]?.requestFocus() }
                    }
                    .focusGroup(),
            ) {
                itemsIndexed(entries, key = { _, entry -> entry.channel.streamUrl }) { index, entry ->
                    LiveNowCard(
                        entry = entry,
                        clock = clock,
                        focusRequester = requesters.getOrPut(entry.channel.streamUrl) { FocusRequester() },
                        onFocused = {
                            val url = entry.channel.streamUrl
                            touchedUrl = url
                            if (restoringUrl == null || restoringUrl == url) {
                                focusedUrl.value = url
                                onFocused(index)
                            }
                        },
                        onClick = {
                            preview?.release()
                            openLiveNow(entry)
                        },
                        picture = if (!largePicture && preview != null && hasFocus && index == focusedIndex) {
                            { LiveNowVideo(preview, entry, playing = true, modifier = Modifier.fillMaxSize()) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

/** Whether Home plays channels: never on TVs with little memory, nor with Live TV's previews off. */
@Composable
internal fun rememberLiveNowPreviewAllowed(): Boolean {
    val context = LocalContext.current
    val previews = rememberLiveTvPreviewsEnabled()
    return previews && remember(context) { !LiveTvDevice.isLowMemory(context) }
}

/** The big picture of the focused channel, and beside it what is on, how far it has got and what follows. */
@Composable
private fun LiveNowPanel(entry: LiveNowEntry, preview: LiveTvPreviewPlayer, playing: Boolean, clock: State<Long>, modifier: Modifier) {
    Row(modifier = modifier.fillMaxWidth().height(PanelPictureHeight), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(NuvioTheme.colors.BackgroundElevated),
            contentAlignment = Alignment.Center,
        ) {
            LiveTvLogo(url = entry.channel.logoUrl, name = entry.channel.name, width = 150.dp, height = 90.dp)
            LiveNowVideo(preview, entry, playing, Modifier.fillMaxSize())
            LiveNowBadge(Modifier.align(Alignment.TopStart).padding(10.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(start = 24.dp)) {
            Text(
                text = entry.channel.name,
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val now = entry.now
            Text(
                text = now?.title ?: stringResource(R.string.live_tv_info_no_guide),
                style = if (now != null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (now != null) {
                LiveTvProgressBar(
                    programme = now,
                    clock = clock,
                    fill = Color.White,
                    track = Color.White.copy(alpha = 0.2f),
                    modifier = Modifier.padding(top = 10.dp).width(260.dp),
                )
                Text(
                    text = "${LiveTvClock.formatSpan(now)}  ·  ${liveTvTimeLeft(now, clock)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 8.dp),
                )
                now.description?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp).widthIn(max = 460.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LiveNowBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.live_tv_live_badge),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = Color.Black,
        modifier = modifier
            .clip(LiveTvPillShape)
            .background(Color.White.copy(alpha = 0.9f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** One channel: its logo and name, what is on now and how far it has got, and what follows. */
@Composable
internal fun LiveNowCard(
    entry: LiveNowEntry,
    clock: State<Long>,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    picture: (@Composable BoxScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Card(
        onClick = onClick,
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard,
        ),
        border = CardDefaults.border(focusedBorder = Border(NuvioTheme.focusRing.border(2.dp), shape = shape)),
        modifier = modifier
            .width(LiveNowCardWidth)
            .height(LiveNowCardHeight)
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        Box(Modifier.fillMaxSize()) {
            if (picture != null) {
                picture()
                // Over the picture, so the words stay readable.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 1f to Color.Black.copy(alpha = 0.8f)),
                    ),
                )
            }
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveTvLogo(url = entry.channel.logoUrl, name = entry.channel.name, width = 58.dp, height = 36.dp)
                    Text(
                        text = entry.channel.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.colors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                val now = entry.now
                Text(
                    text = now?.title ?: stringResource(R.string.live_tv_info_no_guide),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (now != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (now != null) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (now != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        LiveTvProgressBar(
                            programme = now,
                            clock = clock,
                            fill = Color.White,
                            track = Color.White.copy(alpha = 0.2f),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = liveTvTimeLeft(now, clock),
                            style = MaterialTheme.typography.labelSmall,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                entry.next?.let { next ->
                    Text(
                        text = stringResource(R.string.live_tv_info_next, LiveTvClock.formatClock(next.startEpochMs)) + "  " + next.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.colors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * [entry]'s live picture, filling the space it is given; see-through until the picture shows. Plays
 * only once focus has rested on the card, while Home is on screen, and for a few minutes at most.
 */
@Composable
internal fun LiveNowVideo(preview: LiveTvPreviewPlayer, entry: LiveNowEntry?, playing: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sound = rememberLiveTvPreviewSoundEnabled()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = playing && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val channel = entry?.takeIf { it.canPreview }?.channel
    LaunchedEffect(preview, channel?.streamUrl, active, sound) {
        preview.stop()
        if (!active || channel == null) return@LaunchedEffect
        delay(HOME_PREVIEW_DELAY_MS)
        // A song playing in the app goes on: the channel is then silent.
        preview.soundEnabled = sound && !isMusicPlaying(context)
        preview.play(channel)
        delay(HOME_PREVIEW_MAX_MS)
        preview.stop()
    }
    val textureView = remember { TextureView(context) }
    DisposableEffect(preview, textureView) {
        preview.attach(textureView)
        onDispose {
            preview.stop()
            preview.detach(textureView)
        }
    }
    val alpha by animateFloatAsState(if (preview.showingVideo) 1f else 0f, tween(300), label = "liveNowVideo")
    Box(modifier = modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { textureView },
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(preview.aspectRatio)
                .graphicsLayer { this.alpha = alpha },
        )
    }
}

private fun isMusicPlaying(context: Context): Boolean =
    (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true

/** Scrolls only when the focused card is not fully on screen, and then just far enough to show it. */
@OptIn(ExperimentalFoundationApi::class)
private fun keepCardInViewSpec(edgePx: Float): BringIntoViewSpec =
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    object : BringIntoViewSpec {
        override val scrollAnimationSpec: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 700f)

        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            if (containerSize <= 0f || size <= 0f) return 0f
            val edge = edgePx.coerceAtMost((containerSize - size) / 2f).coerceAtLeast(0f)
            val trailing = offset + size
            return when {
                offset < edge -> offset - edge
                trailing > containerSize - edge -> trailing - (containerSize - edge)
                else -> 0f
            }
        }
    }
