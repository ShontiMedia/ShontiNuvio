package com.nuvio.tv.livetv.sports

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavController
import com.nuvio.tv.livetv.data.ShontiLiveTvBridge
import com.nuvio.tv.livetv.model.LiveChannel
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ShontiNuvio: opens [channel] in the app's own player, exactly as picking it in Live TV would (the same link
 * handling, mpv for live channels, ▲▼ zapping); Back returns to where you were. Used by "watch" on the Sports page
 * and by the game reminders and automatic switch anywhere in the app.
 */
internal fun openInShontiPlayer(
    context: Context,
    navController: NavController,
    scope: CoroutineScope,
    profileId: Int,
    channel: LiveChannel,
) {
    val tv = ShontiLiveTvBridge.channelFor(channel.key)
    if (tv == null) {
        Toast.makeText(context, channel.name, Toast.LENGTH_SHORT).show()
        return
    }
    scope.launch {
        val route = runCatching { com.nuvio.tv.ui.reshaped.livetv.liveTvPlayerRoute(tv, profileId) }.getOrNull()
        if (route == null) {
            Toast.makeText(context, channel.name, Toast.LENGTH_SHORT).show()
            return@launch
        }
        runCatching { navController.navigate(route) }
    }
}

/**
 * What "watch" on the Sports page does. The page tunes its player to the game's channel and asks for full screen;
 * here that channel opens in the app's own player instead ([openInShontiPlayer]).
 */
@Composable
fun rememberSportsOpenLive(navController: NavController): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entry = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java) }.getOrNull()
    } ?: return {}
    val playback = remember { entry.sportsPlayback() }
    val liveRepo = remember { entry.sportsLiveRepository() }

    DisposableEffect(playback) {
        val handler: (LiveChannel) -> Unit = { ch -> openInShontiPlayer(context, navController, scope, liveRepo.profileId, ch) }
        playback.onFullscreen = handler
        onDispose { if (playback.onFullscreen === handler) playback.onFullscreen = null }
    }

    return remember(playback) {
        {
            playback.requestFullscreen()
            scope.launch {
                // A channel the page is still checking before it plays takes the request itself (see
                // LiveTvPlaybackController.play). Otherwise the channel already playing in the window
                // (just started, or on before) opens straight away.
                var waited = 0L
                while (playback.playPending && waited < FULLSCREEN_PENDING_WAIT_MS) {
                    delay(50)
                    waited += 50
                }
                if (playback.takeFullscreenRequest()) {
                    val ch = playback.playingChannel
                    if (ch != null && playback.state.value.catchupTitle == null) {
                        playback.stop()
                        openInShontiPlayer(context, navController, scope, liveRepo.profileId, ch)
                    }
                }
            }
            Unit
        }
    }
}

private const val FULLSCREEN_PENDING_WAIT_MS = 5_000L
