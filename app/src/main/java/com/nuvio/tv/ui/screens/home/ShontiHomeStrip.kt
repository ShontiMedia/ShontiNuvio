@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsLaunch
import com.nuvio.tv.livetv.sports.TeamLogo
import com.nuvio.tv.livetv.ui.sportsStatusText
import com.nuvio.tv.livetv.ui.sportsText
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.shonti.launcher.ShontiLauncher
import com.nuvio.tv.shonti.launcher.ShontiQuickSettingsDialog
import com.nuvio.tv.shonti.music.MUSIC_ROUTE
import com.nuvio.tv.shonti.music.MusicPlayer
import com.nuvio.tv.shonti.music.MusicTrack
import com.nuvio.tv.shonti.music.isPodcast
import com.nuvio.tv.shonti.sports.rememberSportsEnabled
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.reshaped.pillnav.PillNavMetrics
import com.nuvio.tv.ui.reshaped.pillnav.PillNavTokens
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Date

/**
 * ShontiNuvio: Home's top corner: a card with the music playing now or a followed team's score, the quick settings
 * button (launcher mode), the weather and the time. The cards are adapted from NuvioTVLauncher
 * (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0).
 *
 * The strip never takes the remote's focus by itself: its buttons can be focused only after [enter], which the menus
 * call (the pill: past its last item, and Down from its last buttons when the strip is in the picture below them;
 * the side menus: Up with nothing above).
 */
@Stable
internal object ShontiHomeStrip {
    /** Something in the strip can be pressed now. */
    var available by mutableStateOf(false)
    /** The remote is in the strip. */
    var entered by mutableStateOf(false)
    /** No room beside the pill: the buttons are in the top picture's corner, below the menu. */
    var belowMenu by mutableStateOf(false)
    /** Home's page is scrolled down: the card leaves the picture corner, where the rows are now. */
    var pageScrolled by mutableStateOf(false)
    /** Back to the top pill menu; null with a side menu. */
    var exitToMenu: (() -> Unit)? = null

    fun enter(): Boolean {
        if (!available) return false
        entered = true
        return true
    }

    /** Down from the pill's buttons at its end (settings, profile). True when the strip is below them and took it. */
    fun enterFromAbove(): Boolean = belowMenu && enter()

    /** With a side menu: an Up press the page did nothing with. True when it was used here. */
    fun onUnusedUp(event: KeyEvent, route: String?, focusManager: FocusManager): Boolean {
        if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionUp || event.nativeKeyEvent.repeatCount > 0) return false
        if (route != Screen.Home.route || !available || entered) return false
        return focusManager.moveFocus(FocusDirection.Up) || enter()
    }
}

/** Tells the strip when the Home page is scrolled down (see [ShontiHomeStrip.pageScrolled]). */
@Composable
internal fun ShontiHomeStripScroll(list: androidx.compose.foundation.lazy.LazyListState) {
    LaunchedEffect(list) {
        androidx.compose.runtime.snapshotFlow { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 60 }
            .collect { ShontiHomeStrip.pageScrolled = it }
    }
    DisposableEffect(list) { onDispose { ShontiHomeStrip.pageScrolled = false } }
}

private sealed interface TopCard {
    data class Music(val track: MusicTrack, val playing: Boolean, val hasNext: Boolean, val error: String?) : TopCard
    data class Game(val event: SportsEvent) : TopCard
}

/**
 * The strip itself, over the whole of Home. With the top pill menu it sits in the menu row, in the corner beside the
 * pill. The pill gets wider with more tabs, so whatever doesn't fit beside it moves inside the top picture's corner.
 */
@Composable
internal fun ShontiHomeStripOverlay(pillNavOn: Boolean, onOpenRoute: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clockOn = remember { ShontiHomeClock.isEnabled(context) }
    val weather = rememberShontiHomeWeather()
    val launcherOn by remember { ShontiLauncher.enabledFlow(context) }.collectAsStateWithLifecycle()
    val cardOn by remember { ShontiHomeCard.enabled(context) }.collectAsStateWithLifecycle()

    val music = if (cardOn) rememberMusicCard() else null
    val sports = if (cardOn && rememberSportsEnabled()) rememberHomeSportsState() else null
    var goalOn by remember { mutableStateOf(false) }
    val goal = sports?.goal
    LaunchedEffect(goal) {
        val fresh = goal != null && System.currentTimeMillis() - goal.atMs < GOAL_FRESH_MS
        goalOn = fresh
        if (fresh) { delay(GOAL_SHOW_MS); goalOn = false }
    }

    // Music and a game take turns; a goal brings the game forward.
    val game = sports?.game?.let { TopCard.Game(it) }
    var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(music != null && game != null) {
        while (music != null && game != null) { delay(TURN_MS); turn++ }
    }
    val current: TopCard? = when {
        game == null -> music
        music == null -> game
        goalOn || turn % 2 == 0 -> game
        else -> music
    }
    // The card under the remote stays put (its scores and song still move on).
    val held = remember { arrayOfNulls<TopCard>(1) }
    val entered = ShontiHomeStrip.entered
    val card: TopCard? = if (!entered) current else when (val h = held[0]) {
        is TopCard.Music -> music ?: h
        is TopCard.Game -> game?.takeIf { it.event.id == h.event.id } ?: h
        null -> null
    }
    SideEffect { held[0] = card }

    val quickOn = launcherOn == true
    val available = card != null || quickOn
    DisposableEffect(available) {
        ShontiHomeStrip.available = available
        onDispose { ShontiHomeStrip.available = false }
    }
    DisposableEffect(Unit) {
        onDispose {
            ShontiHomeStrip.entered = false
            ShontiHomeStrip.belowMenu = false
        }
    }

    var quickOpen by remember { mutableStateOf(false) }
    if (quickOpen) {
        ShontiQuickSettingsDialog(onOpenRoute = { quickOpen = false; onOpenRoute(it) }, onDismiss = { quickOpen = false })
    }

    val menuFocused = LocalSidebarExpanded.current
    // Written while measuring, read only while drawing.
    val placement = remember { StripPlacement() }
    val pageScrolled = ShontiHomeStrip.pageScrolled
    val cornerAlpha = animateFloatAsState(
        if (!pageScrolled || menuFocused || entered || goalOn) 1f else 0f, tween(220), label = "homeStripAlpha",
    )

    Layout(
        modifier = modifier,
        content = {
            Box { if (clockOn || weather != null) InfoRow(clockOn, weather, pillNavOn, placement) }
            Box(Modifier.graphicsLayer { alpha = if (placement.cardInPicture) cornerAlpha.value else 1f }) {
                if (available) {
                    ActionsRow(
                        card = card,
                        goal = goal,
                        quickOn = quickOn,
                        onOpenRoute = onOpenRoute,
                        onQuickSettings = { quickOpen = true },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val info = measurables[0].measure(loose)
        val actions = measurables[1].measure(loose)
        val gapBetween = if (info.width > 0 && actions.width > 0) 10.dp.roundToPx() else 0
        val room = (constraints.maxWidth - PillNavMetrics.barWidthPx) / 2 - (ROW_SIDE_MARGIN + MIN_PILL_GAP).roundToPx()
        val infoInRow = !pillNavOn || info.width <= room
        val actionsInRow = !pillNavOn || (infoInRow && info.width + gapBetween + actions.width <= room)
        placement.infoInPicture = !infoInRow
        placement.cardInPicture = !actionsInRow
        ShontiHomeStrip.belowMenu = !actionsInRow
        val bandTop = if (pillNavOn) PillNavTokens.barTopGap.roundToPx() else 14.dp.roundToPx()
        val band = PillNavTokens.barHeight.roundToPx()
        val pictureTop = (PICTURE_TOP + PICTURE_INSET).roundToPx()
        val pictureEnd = (PICTURE_SIDE + PICTURE_INSET).roundToPx()
        layout(constraints.maxWidth, constraints.maxHeight) {
            val rowEnd = constraints.maxWidth - ROW_SIDE_MARGIN.roundToPx()
            val pictureRight = constraints.maxWidth - pictureEnd
            val infoX = (if (infoInRow) rowEnd else pictureRight) - info.width
            val infoY = if (infoInRow) bandTop + (band - info.height) / 2 else pictureTop + (actions.height - info.height).coerceAtLeast(0) / 2
            info.placeRelative(infoX, infoY)
            val nextToInfo = infoInRow == actionsInRow
            val actionsX = (if (nextToInfo) infoX - gapBetween else pictureRight) - actions.width
            val actionsY = if (actionsInRow) bandTop + (band - actions.height) / 2 else pictureTop
            actions.placeRelative(actionsX, actionsY)
        }
    }
}

private class StripPlacement {
    var infoInPicture by mutableStateOf(false)
    var cardInPicture by mutableStateOf(false)
}

/** The weather and the time: not buttons. */
@Composable
private fun InfoRow(clockOn: Boolean, weather: ShontiHomeWeather.Reading?, pillNavOn: Boolean, placement: StripPlacement) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(clockOn) {
        while (clockOn) {
            now = Date()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val text = remember(now) { DateFormat.getTimeFormat(context).format(now) }
    val style = LocalTextStyle.current.merge(TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
    Row(
        Modifier
            .drawBehind {
                // Over a picture (no menu row behind it) the text needs a dark plate.
                if (!pillNavOn || placement.infoInPicture) {
                    val pad = 12.dp.toPx()
                    drawRoundRect(
                        Color(0x66000000), topLeft = Offset(-pad, -4.dp.toPx()),
                        size = Size(size.width + 2 * pad, size.height + 8.dp.toPx()), cornerRadius = CornerRadius(10.dp.toPx()),
                    )
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (weather != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(weather.kind.icon, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                // Left to right, or the minus of a freezing day lands on the wrong side in Hebrew.
                Text("\u2066${weather.degrees}°\u2069", style = style, maxLines = 1)
            }
        }
        if (clockOn) Text(text, style = style, maxLines = 1)
    }
}

@Composable
private fun rememberMusicCard(): TopCard.Music? {
    val flow = remember {
        MusicPlayer.state.map { s -> s.current?.let { TopCard.Music(it, s.isPlaying || s.isLoading, s.hasNext, s.error) } }.distinctUntilChanged()
    }
    val music by flow.collectAsStateWithLifecycle(null)
    return music
}

@Composable
private fun ActionsRow(
    card: TopCard?,
    goal: HomeGoal?,
    quickOn: Boolean,
    onOpenRoute: (String) -> Unit,
    onQuickSettings: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val contentFocus = LocalContentFocusRequester.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val requesters = remember { List(4) { FocusRequester() } }
    var focusedIndex by remember { mutableIntStateOf(-1) }
    var rowFocused by remember { mutableStateOf(false) }

    // In order from the menu outwards: the card's buttons, then quick settings.
    val cardButtons = when (card) {
        is TopCard.Music -> if (card.hasNext) 3 else 2
        is TopCard.Game -> 1
        null -> 0
    }
    val count = cardButtons + if (quickOn) 1 else 0

    val toPage = {
        if (!focusManager.moveFocus(FocusDirection.Down)) runCatching { contentFocus.requestFocus() }
        Unit
    }
    // What was pressed is about to go away: the remote can't stay on it.
    val leave = { ShontiHomeStrip.exitToMenu?.invoke() ?: toPage() }

    val entered = ShontiHomeStrip.entered
    LaunchedEffect(entered) {
        if (!entered) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { requesters[0].requestFocus() }
        delay(FOCUS_SETTLE_MS)
        if (!rowFocused) ShontiHomeStrip.entered = false
    }
    // Moving between two buttons passes through "nothing focused": closing the strip right then would take the
    // focus away from the next button too. So only when it stays out.
    LaunchedEffect(rowFocused) {
        if (rowFocused || !ShontiHomeStrip.entered) return@LaunchedEffect
        delay(FOCUS_SETTLE_MS)
        ShontiHomeStrip.entered = false
    }
    // The last song has no "next" button: step off it before it's gone.
    LaunchedEffect(count) {
        if (entered && focusedIndex >= count && count > 0) runCatching { requesters[count - 1].requestFocus() }
    }

    fun Modifier.stripItem(index: Int) = this
        .focusRequester(requesters[index])
        .focusProperties { canFocus = ShontiHomeStrip.entered }
        .onFocusChanged { if (it.isFocused) focusedIndex = index else if (focusedIndex == index) focusedIndex = -1 }

    Row(
        Modifier
            .onFocusChanged { rowFocused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        if (ShontiHomeStrip.belowMenu) ShontiHomeStrip.exitToMenu?.invoke()
                        true
                    }
                    Key.DirectionDown -> { toPage(); true }
                    Key.DirectionLeft, Key.DirectionRight -> {
                        val outwards = (event.key == Key.DirectionRight) != rtl
                        val target = focusedIndex + if (outwards) 1 else -1
                        when {
                            target in 0 until count -> { runCatching { requesters[target].requestFocus() }; true }
                            target >= count -> true
                            // Before the first button: the top menu, or the side menu's own opening key.
                            else -> ShontiHomeStrip.exitToMenu?.let { it(); true } ?: false
                        }
                    }
                    else -> false
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (card) {
            is TopCard.Music -> MusicCard(
                card = card,
                item = { Modifier.stripItem(it) },
                onOpen = { onOpenRoute(MUSIC_ROUTE) },
                onStop = { leave(); MusicPlayer.stop() },
            )
            is TopCard.Game -> GameCard(
                ev = card.event,
                goal = goal,
                buttonModifier = Modifier.stripItem(0),
                onOpen = {
                    SportsLaunch.openEvent(card.event.id, SportsLaunch.Origin(Screen.Home.route, "Home"))
                    onOpenRoute(Screen.Sports.route)
                },
                // A live game isn't hidden; it goes when it ends.
                onDismiss = { if (card.event.state != GameState.LIVE) { leave(); ShontiHomeCard.dismiss(context, card.event) } },
            )
            null -> Unit
        }
        if (quickOn) {
            Box(Modifier.size(CARD_HEIGHT).clip(CircleShape).background(Color.Black.copy(alpha = CARD_FILL))) {
                CardButton(
                    onClick = onQuickSettings,
                    modifier = Modifier.fillMaxSize().stripItem(cardButtons),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Default.Tune, heEn("הגדרות מהירות", "Quick settings"), tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}

@Composable
private fun CardButton(
    onClick: () -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(7.dp),
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = Color.White.copy(alpha = 0.22f),
            focusedContentColor = Color.White,
            pressedContainerColor = Color.White.copy(alpha = 0.22f),
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, NuvioTheme.colors.FocusRing), shape = shape)),
    ) {
        Box(Modifier.fillMaxHeight().align(Alignment.Center), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun CardFrame(modifier: Modifier = Modifier, borderColor: Color = Color.White.copy(alpha = 0.12f), content: @Composable RowScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .height(CARD_HEIGHT)
            .clip(shape)
            .background(Color.Black.copy(alpha = CARD_FILL))
            .border(BorderStroke(1.dp, borderColor), shape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/** The song playing now: OK opens Music, a held OK stops it; pause and next beside it. */
@Composable
private fun MusicCard(card: TopCard.Music, item: @Composable (Int) -> Modifier, onOpen: () -> Unit, onStop: () -> Unit) {
    CardFrame {
        CardButton(onClick = onOpen, onLongClick = onStop, modifier = item(0).fillMaxHeight()) {
            Row(
                Modifier.fillMaxHeight().padding(start = 4.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.MusicNote, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                    card.track.artworkUrl?.let {
                        AsyncImage(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Text(
                    card.error ?: listOf(card.track.title, card.track.artist).filter { it.isNotBlank() }.joinToString(" · "),
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = if (card.error != null) 300.dp else 210.dp),
                )
            }
        }
        IconButton(
            if (card.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            if (card.playing) heEn("השהיה", "Pause") else heEn("ניגון", "Play"),
            item(1),
        ) { MusicPlayer.togglePlay() }
        if (card.hasNext) IconButton(Icons.Default.SkipNext, if (card.track.isPodcast) heEn("הפרק הבא", "Next episode") else heEn("השיר הבא", "Next song"), item(2)) { MusicPlayer.next() }
    }
}

@Composable
private fun IconButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    CardButton(onClick = onClick, modifier = modifier.size(CARD_HEIGHT - 6.dp)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

/** A followed team's game. On a goal the card glows, says who scored and rolls the new score in. */
@Composable
private fun GameCard(ev: SportsEvent, goal: HomeGoal?, buttonModifier: Modifier, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val sport = SportsCatalog.league(ev.leagueId)?.sport ?: return
    val sides = ev.ordered(sport)
    if (sides.size != 2) return
    val live = ev.state == GameState.LIVE
    val upcoming = ev.state == GameState.PRE
    val fresh = goal?.takeIf { it.gameId == ev.id && live && System.currentTimeMillis() - it.atMs < GOAL_FRESH_MS }
    val big = fresh != null && isBigScore(ev)
    val glow = remember(fresh) { Animatable(0f) }
    val pop = remember(fresh) { Animatable(0f) }
    val roll = remember(fresh) { Animatable(if (fresh == null) 1f else 0f) }
    val banner = remember(fresh) { Animatable(0f) }
    LaunchedEffect(fresh) {
        if (fresh == null) return@LaunchedEffect
        if (!big) { roll.animateTo(1f, tween(400)); return@LaunchedEffect }
        delay(450)
        launch { glow.animateTo(1f, tween(350)) }
        if (fresh.followedScorer != null) {
            banner.animateTo(1f, tween(250))
            delay(1_600)
            banner.animateTo(0f, tween(250))
        }
        pop.animateTo(1f, tween(300))
        roll.animateTo(1f, tween(400))
        delay(150)
        pop.animateTo(0f, tween(400))
        delay(600)
        glow.animateTo(0f, tween(900))
    }

    @Composable
    fun score(side: Side) {
        val home = side === ev.home
        val other = if (home) ev.away else ev.home
        ScoreFigure(
            score = side.score.orEmpty(),
            lost = ev.state == GameState.POST && other?.winner == true && !side.winner,
            rollFrom = fresh?.takeIf { it.home == home }?.from,
            pop = pop.value, roll = roll.value, glow = glow.value,
        )
    }

    Box(contentAlignment = Alignment.Center) {
        CardFrame(
            modifier = Modifier.drawBehind {
                val g = glow.value
                if (g <= 0f) return@drawBehind
                // A soft glow: a few widening, fading outlines round the card.
                GLOW_ALPHAS.forEachIndexed { i, a ->
                    val o = (2 + i * 3).dp.toPx()
                    drawRoundRect(
                        color = GoalYellow.copy(alpha = a * g), topLeft = Offset(-o, -o),
                        size = Size(size.width + 2 * o, size.height + 2 * o),
                        cornerRadius = CornerRadius(10.dp.toPx() + o), style = Stroke(3.dp.toPx()),
                    )
                }
            },
            borderColor = lerp(Color.White.copy(alpha = 0.12f), GoalYellow.copy(alpha = 0.75f), glow.value),
        ) {
            CardButton(onClick = onOpen, onLongClick = onDismiss, modifier = buttonModifier.fillMaxHeight()) {
                Row(
                    Modifier.fillMaxHeight().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TeamLogo(sides[0].team, 20.dp)
                    TeamName(sides[0])
                    if (upcoming) {
                        Text("–", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                    } else {
                        score(sides[0])
                        Text("–", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                        score(sides[1])
                    }
                    TeamName(sides[1])
                    TeamLogo(sides[1].team, 20.dp)
                    val context = LocalContext.current
                    Text(
                        text = when {
                            upcoming -> DateFormat.getTimeFormat(context).format(Date(ev.startMs))
                            live -> ev.status?.takeIf { it.isNotBlank() }?.let { sportsStatusText(it, sport) } ?: heEn("חי", "LIVE")
                            else -> heEn("סופי", "Final")
                        },
                        color = if (live) Color(0xFFFF5A5A) else Color.White.copy(alpha = 0.7f),
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                }
            }
        }
        val scorer = fresh?.followedScorer?.takeIf { big }
        if (scorer != null && banner.value > 0f) {
            Box(
                Modifier
                    .height(20.dp)
                    .graphicsLayer { alpha = banner.value; translationY = -(1f - banner.value) * size.height }
                    .background(GoalYellow, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val name = sportsText(scorer)
                Text(
                    if (sport.homeFirst) heEn("גול ל$name!", "$name score!") else heEn("$name קלעו!", "$name score!"),
                    color = Color(0xFF0B0C10), fontSize = 11.sp, fontWeight = FontWeight.Black, maxLines = 1,
                )
            }
        }
    }
}

/** The team's Hebrew name where there is one (the Israeli leagues), else its short letters. */
@Composable
private fun TeamName(side: Side) {
    val hebrew = sportsText(side.team.name)
    Text(
        if (hebrew != side.team.name) hebrew else side.team.abbr,
        color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp),
    )
}

@Composable
private fun ScoreFigure(score: String, lost: Boolean, rollFrom: String?, pop: Float, roll: Float, glow: Float) {
    val color = lerp(if (lost) Color.White.copy(alpha = 0.72f) else Color.White, GoalYellow, if (rollFrom != null) 0.7f * glow else 0f)
    val p = if (rollFrom != null) pop else 0f
    val style = LocalTextStyle.current.merge(TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold))
    Box(Modifier.graphicsLayer { scaleX = 1f + 0.32f * p; scaleY = 1f + 0.32f * p }.clipToBounds()) {
        if (rollFrom != null && roll < 1f) {
            Text(rollFrom, style = style, maxLines = 1, modifier = Modifier.graphicsLayer { translationY = -roll * size.height })
            Text(score, style = style, maxLines = 1, modifier = Modifier.graphicsLayer { translationY = (1f - roll) * size.height })
        } else {
            Text(score, style = style, maxLines = 1)
        }
    }
}

private const val FOCUS_SETTLE_MS = 120L
private const val TURN_MS = 12_000L
private const val GOAL_FRESH_MS = 6_000L
private const val GOAL_SHOW_MS = 8_000L
private const val CARD_FILL = 0.45f
private val CARD_HEIGHT = 36.dp
private val GoalYellow = Color(0xFFFFD54A)
private val GLOW_ALPHAS = floatArrayOf(0.45f, 0.25f, 0.12f, 0.05f)

private val ROW_SIDE_MARGIN = 32.dp
private val MIN_PILL_GAP = 12.dp

// Where the Home top picture starts under the pill menu.
private val PICTURE_TOP = 70.dp
private val PICTURE_SIDE = 48.dp
private val PICTURE_INSET = 14.dp
