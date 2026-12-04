package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shonti sleep timer: pauses playback after N minutes or at the end of the
 * current episode. Once paused, the player stops keeping the screen on, so the
 * TV's own screensaver / sleep takes over.
 *
 * The timer lives in a process-wide object so it survives the player moving
 * to the next episode (autoplay) within the same session.
 */
internal sealed interface SleepTimerMode {
    data object Off : SleepTimerMode
    data class Minutes(val minutes: Int, val endAtElapsedMs: Long) : SleepTimerMode
    data object EndOfEpisode : SleepTimerMode
}

internal object ShontiSleepTimer {
    private val _mode = MutableStateFlow<SleepTimerMode>(SleepTimerMode.Off)
    val mode = _mode.asStateFlow()

    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible = _dialogVisible.asStateFlow()

    val MINUTE_OPTIONS = listOf(15, 30, 45, 60, 90, 120)

    fun openDialog() { _dialogVisible.value = true }
    fun closeDialog() { _dialogVisible.value = false }

    fun setMinutes(minutes: Int) {
        _mode.value = SleepTimerMode.Minutes(
            minutes = minutes,
            endAtElapsedMs = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
        )
    }

    fun setEndOfEpisode() { _mode.value = SleepTimerMode.EndOfEpisode }

    fun cancel() { _mode.value = SleepTimerMode.Off }
}

private const val SLEEP_WARNING_MS = 60_000L
private const val END_OF_EPISODE_REMAINING_MS = 25_000L

/**
 * Drives the timer while the player is on screen: shows the picker dialog,
 * a corner countdown in the last minute, and pauses when time is up.
 */
@Composable
internal fun ShontiSleepTimerHost(
    isPlaying: Boolean,
    timeline: kotlinx.coroutines.flow.StateFlow<PlaybackTimelineState>,
    postPlayShowing: Boolean,
    isLive: Boolean,
    brightness: Float,
    onPause: () -> Unit,
) {
    val mode by ShontiSleepTimer.mode.collectAsState()
    val timelineState by timeline.collectAsState()
    val positionMs = timelineState.currentPosition
    val durationMs = timelineState.duration
    val dialogVisible by ShontiSleepTimer.dialogVisible.collectAsState()
    val playingNow by rememberUpdatedState(isPlaying)
    val pause by rememberUpdatedState(onPause)
    var remainingMs by remember { mutableLongStateOf(-1L) }

    // Minutes mode: tick once a second.
    LaunchedEffect(mode) {
        val current = mode
        if (current !is SleepTimerMode.Minutes) {
            remainingMs = -1L
            return@LaunchedEffect
        }
        while (true) {
            val left = current.endAtElapsedMs - android.os.SystemClock.elapsedRealtime()
            remainingMs = left.coerceAtLeast(0L)
            if (left <= 0L) {
                if (playingNow) pause()
                ShontiSleepTimer.cancel()
                break
            }
            delay(1_000L)
        }
    }

    // End-of-episode mode: pause just before the credits roll into the next episode.
    LaunchedEffect(mode, positionMs, durationMs, postPlayShowing) {
        if (mode !is SleepTimerMode.EndOfEpisode || isLive) return@LaunchedEffect
        val nearEnd = durationMs > 60_000L && durationMs - positionMs <= END_OF_EPISODE_REMAINING_MS
        if (nearEnd || postPlayShowing) {
            if (playingNow) pause()
            ShontiSleepTimer.cancel()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (mode is SleepTimerMode.Minutes && remainingMs in 0..SLEEP_WARNING_MS) {
            Text(
                text = stringResource(R.string.shonti_sleep_timer_warning, (remainingMs / 1000L).toInt()),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }

    if (dialogVisible) {
        ShontiSleepTimerDialog(
            mode = mode,
            isLive = isLive,
            brightness = brightness,
            onDismiss = { ShontiSleepTimer.closeDialog() }
        )
    }
}

@Composable
private fun ShontiSleepTimerDialog(
    mode: SleepTimerMode,
    isLive: Boolean,
    brightness: Float,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .playerControlsBrightness(brightness)
                .width(340.dp)
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .background(NuvioTheme.colors.BackgroundElevated)
        ) {
            Column(
                modifier = Modifier.padding(NuvioTheme.spacing.xl),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.shonti_sleep_timer_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.shonti_sleep_timer_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                SleepTimerItem(
                    text = stringResource(R.string.shonti_sleep_timer_off),
                    selected = mode is SleepTimerMode.Off,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = { ShontiSleepTimer.cancel(); onDismiss() }
                )
                if (!isLive) {
                    SleepTimerItem(
                        text = stringResource(R.string.shonti_sleep_timer_end_of_episode),
                        selected = mode is SleepTimerMode.EndOfEpisode,
                        onClick = { ShontiSleepTimer.setEndOfEpisode(); onDismiss() }
                    )
                }
                ShontiSleepTimer.MINUTE_OPTIONS.forEach { minutes ->
                    SleepTimerItem(
                        text = stringResource(R.string.shonti_sleep_timer_minutes, minutes),
                        selected = (mode as? SleepTimerMode.Minutes)?.minutes == minutes,
                        onClick = { ShontiSleepTimer.setMinutes(minutes); onDismiss() }
                    )
                }
            }
        }
    }
}

@Composable
private fun SleepTimerItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.colors(
            containerColor = if (selected) NuvioTheme.colors.FocusBackground.copy(alpha = 0.45f)
            else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        shape = CardDefaults.shape(shape = RoundedCornerShape(10.dp))
    ) {
        Text(
            text = if (selected) "✓  $text" else text,
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.lg, vertical = 12.dp)
        )
    }
}
