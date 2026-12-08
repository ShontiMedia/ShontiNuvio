package com.nuvio.tv.livetv.sports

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ShontiNuvio: what "watch" on the Sports page does. The page first tunes its player to the game's channel and
 * then asks for full screen; here that channel opens in the app's own player instead, exactly as picking it in
 * Live TV would (the same link handling, mpv for live channels, ▲▼ zapping), and Back returns to Sports.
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

    fun open(channel: LiveChannel) {
        val tv = ShontiLiveTvBridge.channelFor(channel.key)
        if (tv == null) {
            Toast.makeText(context, channel.name, Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val route = runCatching {
                com.nuvio.tv.ui.reshaped.livetv.liveTvPlayerRoute(tv, liveRepo.profileId)
            }.getOrNull()
            if (route == null) {
                Toast.makeText(context, channel.name, Toast.LENGTH_SHORT).show()
                return@launch
            }
            runCatching { navController.navigate(route) }
        }
    }

    DisposableEffect(playback) {
        playback.onFullscreen = { ch -> open(ch) }
        onDispose { if (playback.onFullscreen != null) playback.onFullscreen = null }
    }

    return remember(playback) {
        {
            playback.requestFullscreen()
            // Already on this channel in the window: the page starts nothing new, so open what's playing.
            scope.launch {
                delay(1_500)
                if (playback.takeFullscreenRequest()) {
                    val ch = playback.playingChannel
                    if (ch != null && playback.state.value.catchupTitle == null) {
                        playback.stop()
                        open(ch)
                    }
                }
            }
            Unit
        }
    }
}
