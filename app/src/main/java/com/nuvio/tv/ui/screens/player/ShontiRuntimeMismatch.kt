package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/**
 * ShontiNuvio wrong-file guard, adapted from Nuvio KE's runtime-mismatch warning (GPL-3.0,
 * Arshad-Kamal/Nuvio-KE, RuntimeMismatchPolicy). When the file that starts playing is much longer
 * or shorter than the title's runtime from its metadata, the addon most likely served another
 * title or episode under the same name (a same-name film, the wrong episode of a season pack).
 * Playback pauses at 0:00 and asks: pick another source, or play anyway.
 */
data class ShontiRuntimeMismatch(val durationMs: Long, val expectedRuntimeMs: Long, val episode: Boolean)

internal object ShontiRuntimeMismatchPolicy {
    /** Films: more than 10% off either way warns. */
    const val MOVIE_TOLERANCE = 0.10

    /** Episodes: listed runtimes are coarse (22 min sitcoms listed at 30), a wrong show is ~half or double. */
    const val EPISODE_TOLERANCE = 0.35

    /** Metadata runtimes are whole minutes. */
    const val MIN_TOLERANCE_MS = 60_000L

    /** Below this the metadata is too coarse to judge (clips, extras). */
    const val MIN_JUDGED_RUNTIME_MS = 5L * 60_000L

    /** Only judged at the start; a resumed playback (saved position) is never judged. */
    const val MAX_WARN_POSITION_MS = 60_000L

    fun evaluate(durationMs: Long, expectedRuntimeMs: Long?, episode: Boolean): ShontiRuntimeMismatch? {
        val expected = expectedRuntimeMs?.takeIf { it >= MIN_JUDGED_RUNTIME_MS } ?: return null
        if (durationMs <= 0L) return null
        val ratio = if (episode) EPISODE_TOLERANCE else MOVIE_TOLERANCE
        val tolerance = maxOf((expected * ratio).toLong(), MIN_TOLERANCE_MS)
        return if (abs(durationMs - expected) > tolerance) {
            ShontiRuntimeMismatch(durationMs, expected, episode)
        } else {
            null
        }
    }

    /**
     * A file of a few seconds is broken, not another film. It is left to end by itself, which moves on to the next
     * source (see [endedWithoutOpening]). mpv has no such step, so there it is still asked about.
     */
    fun leavesToNextSource(durationMs: Long, usingMpv: Boolean): Boolean = !usingMpv && durationMs in 1 until UNOPENED_END_MS

    /** "112 min", "1h 52m", "1 h 52 min", "2h", "52" -> minutes. */
    fun parseRuntimeMinutes(raw: String?): Int? {
        val text = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val hours = Regex("(\\d+)\\s*h").find(text)?.groupValues?.get(1)?.toIntOrNull()
        val minutes = Regex("(\\d+)\\s*m").find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (hours != null || minutes != null) return (hours ?: 0) * 60 + (minutes ?: 0)
        return Regex("^(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
    }
}

/** Called on every playback timeline tick (ExoPlayer and MPV). Judges each stream once. */
internal fun PlayerRuntimeController.shontiCheckRuntimeMismatch(positionMs: Long, durationMs: Long, isLive: Boolean) {
    if (durationMs <= 0L || isLive) return
    if (ShontiRuntimeMismatchPolicy.leavesToNextSource(durationMs, isUsingMpvEngine())) return
    val url = currentStreamUrl
    if (shontiRuntimeCheckedUrl == url) return
    val type = contentType?.lowercase()
    if (type != "movie" && type != "series") {
        shontiRuntimeCheckedUrl = url
        return
    }
    val season = currentSeason
    val episodeNumber = currentEpisode
    val isEpisode = type != "movie" && season != null && episodeNumber != null
    val runtimeMinutes = if (isEpisode) {
        metaVideos.firstOrNull { it.season == season && it.episode == episodeNumber }?.runtime
            ?: shontiMetaRuntimeMinutes
    } else {
        shontiMetaRuntimeMinutes
    }
    // Metadata can arrive a little after playback starts: wait for it, but only near the start.
    if (runtimeMinutes == null && positionMs <= ShontiRuntimeMismatchPolicy.MAX_WARN_POSITION_MS) return
    shontiRuntimeCheckedUrl = url
    if (positionMs > ShontiRuntimeMismatchPolicy.MAX_WARN_POSITION_MS) return
    val mismatch = ShontiRuntimeMismatchPolicy.evaluate(
        durationMs = durationMs,
        expectedRuntimeMs = runtimeMinutes?.let { it * 60_000L },
        episode = isEpisode
    )
    Log.i("ShontiRuntimeGuard", "warn=${mismatch != null} durationMs=$durationMs runtimeMin=$runtimeMinutes pos=$positionMs")
    if (mismatch == null) return
    _uiState.update { it.copy(shontiRuntimeMismatch = mismatch, showControls = false) }
    if (isPlaybackCurrentlyPlaying()) onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
    onEvent(PlayerEvent.OnSeekTo(0L), showPlaybackControls = false)
}

internal fun PlayerRuntimeController.onShontiRuntimeMismatchChoice(playAnyway: Boolean) {
    _uiState.update { it.copy(shontiRuntimeMismatch = null) }
    if (playAnyway) {
        if (!isPlaybackCurrentlyPlaying()) onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
    } else {
        showSourcesPanel()
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ShontiRuntimeMismatchDialog(
    mismatch: ShontiRuntimeMismatch,
    onPickAnother: () -> Unit,
    onPlayAnyway: () -> Unit
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(mismatch) { focus.requestFocus() }
    val fileMinutes = ((mismatch.durationMs + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
    val expectedMinutes = ((mismatch.expectedRuntimeMs + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
    NuvioDialog(
        onDismiss = onPickAnother,
        title = stringResource(
            if (mismatch.episode) R.string.shonti_runtime_mismatch_title_episode else R.string.shonti_runtime_mismatch_title_movie
        ),
        width = 620.dp,
        usePlatformDefaultWidth = false
    ) {
        Text(
            text = stringResource(R.string.shonti_runtime_mismatch_body, fileMinutes, expectedMinutes),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextPrimary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = onPickAnother, modifier = Modifier.focusRequester(focus)) {
                Text(stringResource(R.string.shonti_runtime_mismatch_pick_another))
            }
            Button(onClick = onPlayAnyway) {
                Text(stringResource(R.string.shonti_runtime_mismatch_play_anyway))
            }
        }
    }
}
