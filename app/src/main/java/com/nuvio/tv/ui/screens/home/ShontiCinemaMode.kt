package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ShontiNuvio "מצב קולנוע" (idea from Eclipse TV): when the remote is left alone on Home for a few seconds,
 * the title in focus fills the whole screen (backdrop, logo, year/genre/length, description). Any key
 * closes it and is swallowed, so OK doesn't also open the title. Not while a hero trailer plays. The
 * ambient slideshow, when its own timer comes, takes over from it as from any other window.
 */
object ShontiCinemaMode {
    private const val PREFS = "shonti_home"
    private const val KEY = "cinema_mode_seconds"
    const val DEFAULT_SECONDS = 30
    val CHOICES = listOf(0, 10, 20, 30)

    private val _seconds = MutableStateFlow(-1)
    val seconds: StateFlow<Int> = _seconds.asStateFlow()

    fun read(context: Context): Int {
        if (_seconds.value < 0) {
            _seconds.value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY, DEFAULT_SECONDS).takeIf { it in CHOICES } ?: DEFAULT_SECONDS
        }
        return _seconds.value
    }

    fun set(context: Context, seconds: Int) {
        val v = seconds.takeIf { it in CHOICES } ?: DEFAULT_SECONDS
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, v).apply()
        _seconds.value = v
    }

    /** Off -> 10 -> 20 -> 30 -> Off. */
    fun next(context: Context) {
        val i = CHOICES.indexOf(read(context))
        set(context, CHOICES[(i + 1) % CHOICES.size])
    }
}

@androidx.compose.runtime.Immutable
internal data class CinemaTitle(
    val title: String,
    val logo: String?,
    val backdrop: String,
    val description: String?,
    val info: String,
)

internal fun HeroPreview.toCinemaTitle(showImdb: Boolean): CinemaTitle? {
    val art = (frozenBackdropUrl ?: backdrop ?: imageUrl)?.takeIf { it.isNotBlank() } ?: return null
    if (title.isBlank()) return null
    val info = listOfNotNull(yearText, genres.firstOrNull(), runtimeText, imdbText?.takeIf { showImdb && it.isNotBlank() }?.let { "IMDb $it" })
        .filter { it.isNotBlank() }.joinToString("   •   ")
    return CinemaTitle(title, frozenLogoUrl ?: logo, art, description, info)
}

internal fun MetaPreview.toCinemaTitle(showImdb: Boolean): CinemaTitle? {
    val art = (background ?: landscapePoster)?.takeIf { it.isNotBlank() } ?: return null
    if (name.isBlank()) return null
    val info = listOfNotNull(releaseInfo, genres.firstOrNull(), runtime, imdbRating?.takeIf { showImdb && it > 0f }?.let { "IMDb %.1f".format(it) })
        .filter { it.isNotBlank() }.joinToString("   •   ")
    return CinemaTitle(name, logo, art, description, info)
}

/** The billboard moves on by itself, so a picture that hangs must not hold up the next title. */
private const val BACKDROP_WAIT_MS = 30_000L

private fun cinemaBackdrop(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context).data(url).size(1920, 1080).build()

@Composable
internal fun ShontiCinemaMode(
    titleProvider: () -> CinemaTitle?,
    trailerPlaying: () -> Boolean = { false },
) {
    val context = LocalContext.current
    val controller = LocalAmbientIdleController.current ?: return
    val secondsFlow = remember { ShontiCinemaMode.read(context); ShontiCinemaMode.seconds }
    val seconds by secondsFlow.collectAsState()
    if (seconds <= 0) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val latestTitle = rememberUpdatedState(titleProvider)
    val latestTrailer = rememberUpdatedState(trailerPlaying)
    var shown by remember { mutableStateOf<CinemaTitle?>(null) }

    LaunchedEffect(seconds, controller) {
        val timeout = seconds * 1000L
        // Its picture didn't load: not asked for again every half second while the same title stays in focus.
        var failedBackdrop: String? = null
        while (true) {
            delay(500)
            if (shown != null) continue
            val idleFor = SystemClock.uptimeMillis() - controller.lastInteractionAt.value
            if (idleFor < timeout) {
                failedBackdrop = null
                continue
            }
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !view.hasWindowFocus()) continue
            if (controller.isShowing.value || latestTrailer.value()) continue
            val title = latestTitle.value() ?: continue
            if (title.backdrop == failedBackdrop) continue
            // Open with the picture ready: on a slow connection this was a dark screen with only text.
            val touchedAt = controller.lastInteractionAt.value
            val picture = withTimeoutOrNull(BACKDROP_WAIT_MS) { context.imageLoader.execute(cinemaBackdrop(context, title.backdrop)) }
            if (picture !is SuccessResult) {
                failedBackdrop = title.backdrop
                continue
            }
            if (controller.lastInteractionAt.value != touchedAt || latestTitle.value()?.backdrop != title.backdrop) continue
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !view.hasWindowFocus()) continue
            if (controller.isShowing.value || latestTrailer.value()) continue
            shown = title
        }
    }

    val title = shown ?: return
    fun close() {
        shown = null
        controller.onInteraction()
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The slideshow closes every window when its time comes; this one too.
        AmbientDialogEffect(onDismiss = ::close)
        val focus = remember { FocusRequester() }
        var visible by remember { mutableStateOf(false) }
        val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(450), label = "cinema")
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        var logoFailed by remember(title) { mutableStateOf(false) }
        var logoDrawn by remember(title) { mutableStateOf(false) }
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                // Swallow the whole press; close when the key is released so OK/Back don't reach Home.
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyUp) close()
                    true
                }
                .focusable()
                .graphicsLayer { this.alpha = alpha }
                .background(Color.Black)
        ) {
            val model = remember(title.backdrop) { cinemaBackdrop(context, title.backdrop) }
            AsyncImage(model = model, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            val side = listOf(Color(0xB3000000), Color.Transparent)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.horizontalGradient(if (rtl) side.reversed() else side))
                    .background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0xEE000000)))
            )
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 56.dp, vertical = 48.dp)
                    .fillMaxWidth(0.6f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // The name stays until the logo is really there; a slow logo used to leave an empty line.
                Box(contentAlignment = Alignment.CenterStart) {
                    if (!logoDrawn) {
                        Text(title.title, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (!title.logo.isNullOrBlank() && !logoFailed) {
                        AsyncImage(
                            model = title.logo,
                            contentDescription = title.title,
                            modifier = Modifier.widthIn(max = 380.dp).height(110.dp),
                            alignment = Alignment.CenterStart,
                            contentScale = ContentScale.Fit,
                            onSuccess = { logoDrawn = true },
                            onError = { logoFailed = true },
                        )
                    }
                }
                if (title.info.isNotEmpty()) Text(title.info, color = Color(0xFFD6CCFF), fontSize = 17.sp)
                title.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color.White, fontSize = 18.sp, lineHeight = 25.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        LaunchedEffect(Unit) {
            runCatching { focus.requestFocus() }
            visible = true
        }
    }
}
