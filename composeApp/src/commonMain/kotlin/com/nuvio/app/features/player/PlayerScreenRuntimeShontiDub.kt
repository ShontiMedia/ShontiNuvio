package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.shonti.dub.ShontiDub
import com.nuvio.app.shonti.dub.ShontiDubLine
import com.nuvio.app.shonti.dub.ShontiDubObstacle
import com.nuvio.app.shonti.dub.ShontiDubText
import com.nuvio.app.shonti.dub.ShontiDubVoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ShontiNuvio: feeds the local dub with the Hebrew subtitle on screen and the film's position. Follows the
 * subtitle through sync changes and swaps, and stops with the player, the switch or a cast.
 */
@Composable
internal fun PlayerScreenRuntime.BindShontiDubEffect() {
    val enabled by ShontiDub.enabled.collectAsState()
    val state by ShontiDub.state.collectAsState()
    val woman by ShontiDub.woman.collectAsState()
    val man by ShontiDub.man.collectAsState()
    val perCharacter by ShontiDub.perCharacter.collectAsState()
    val voices = ShontiDubVoices(woman, man, perCharacter)
    val controller = playerController
    val available = state.supported && !state.tooSlow && !isLiveTvPlayback && playbackSnapshot.castDeviceName == null
    val wanted = enabled && available && state.downloaded && !state.downloading

    // Listens from the start of the film, also while the dub is off: turned on in the middle, it would otherwise
    // not know who speaks in the part that is already downloaded.
    val listening = available && (state.downloaded || state.downloading)
    DisposableEffect(controller, listening) {
        if (listening) controller?.setShontiDubActive(true)
        onDispose { controller?.setShontiDubActive(false) }
    }

    LaunchedEffect(controller, wanted, voices) {
        val platform = ShontiDub.platform
        if (!wanted || controller == null || platform == null) return@LaunchedEffect
        if (!controller.supportsShontiDub) {
            ShontiDub.update { it.copy(obstacle = ShontiDubObstacle.OTHER_PLAYER) }
            return@LaunchedEffect
        }
        try {
            launch {
                snapshotFlow { playbackSnapshot }.collect {
                    platform.position(it.positionMs, it.isPlaying, it.playbackSpeed)
                }
            }
            var shown: List<Triple<Long, Long, String>>? = null
            var shownDelay = 0
            var speaking = false
            while (true) {
                val cues = controller.shontiDubCues()
                val shift = subtitleDelayMs - audioDelayMs
                if (cues !== shown || shift != shownDelay) {
                    shown = cues
                    shownDelay = shift
                    val lines = withContext(Dispatchers.Default) { shiftedLines(cues, shift) }
                    if (lines.isNotEmpty() || speaking) {
                        speaking = true
                        platform.speak(lines, voices, controller::setShontiDubGain)
                        playbackSnapshot.let { platform.position(it.positionMs, it.isPlaying, it.playbackSpeed) }
                    }
                    val obstacle = if (lines.isEmpty()) ShontiDubObstacle.NO_HEBREW_SUBTITLES else ShontiDubObstacle.NONE
                    ShontiDub.update { it.copy(obstacle = obstacle) }
                }
                delay(500)
            }
        } finally {
            platform.stop()
        }
    }
}

private fun shiftedLines(cues: List<Triple<Long, Long, String>>, shiftMs: Int): List<ShontiDubLine> {
    if (!ShontiDubText.isHebrew(cues)) return emptyList()
    return ShontiDubText.lines(cues).map { it.copy(startMs = it.startMs + shiftMs, endMs = it.endMs + shiftMs) }
}

/**
 * The quick button. False when the audio panel should open instead: the voices aren't downloaded yet, or the
 * dub is on but can't speak here, which the panel explains.
 */
internal fun PlayerScreenRuntime.toggleShontiDub(): Boolean {
    val state = ShontiDub.state.value
    if (!state.downloaded || state.downloading || state.tooSlow) return false
    val turnOn = !ShontiDub.enabled.value
    ShontiDub.setEnabled(turnOn)
    val controller = playerController
    return !turnOn || (controller?.supportsShontiDub == true && ShontiDubText.isHebrew(controller.shontiDubCues()))
}
