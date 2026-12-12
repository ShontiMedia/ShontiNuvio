package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.delay

/**
 * ShontiNuvio: clearer subtitles (idea from AsafNuvio TV, 2026-12-08).
 * - Our Hebrew subtitles addon writes how well a subtitle matches the playing file into its label
 *   ("עברית · Wizdom · 94% · <release>"); the subtitle list shows it as a coloured badge.
 * - A few seconds into each episode, a short line says which subtitle was chosen.
 */
internal object ShontiSubtitleMatch {
    // "· 94% ·" or a trailing "· 94%": only a percentage that is its own part of the label.
    private val PERCENT = Regex("""(?:^|·)\s*(\d{1,3})%\s*(?=·|$)""")

    fun percent(label: String?): Int? =
        label?.let { PERCENT.find(it)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100) }

    /** The label without the percentage, which the badge shows instead. */
    fun withoutPercent(label: String): String =
        label.replace(PERCENT, "").replace(Regex("""\s{2,}"""), " ").trim().trim('·').trim()

    fun isOurAi(subtitle: Subtitle): Boolean =
        subtitle.label?.contains("AI SUBTITLES BY SHONTI", ignoreCase = true) == true
}

/** "התאמה 94%": green from 80, yellow from 50, red below. */
@Composable
internal fun ShontiMatchBadge(percent: Int, modifier: Modifier = Modifier) {
    val color = when {
        percent >= 80 -> Color(0xFF2E9E5B)
        percent >= 50 -> Color(0xFFC7951C)
        else -> Color(0xFFC2413A)
    }
    Box(modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(
            stringResource(R.string.shonti_sub_match, percent),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Once per episode, a few seconds after it starts playing: which subtitle the player chose. */
@Composable
internal fun ShontiSubtitleChosenNotice(uiState: PlayerUiState, modifier: Modifier = Modifier) {
    var text by remember { mutableStateOf<String?>(null) }
    var shownFor by remember { mutableStateOf<String?>(null) }
    val episodeKey = uiState.currentVideoId ?: uiState.title
    val chosen = stringResource(R.string.shonti_sub_chosen)
    val chosenAi = stringResource(R.string.shonti_sub_chosen_ai)
    val builtIn = stringResource(R.string.shonti_sub_builtin)
    val none = stringResource(R.string.shonti_sub_none)
    val match = stringResource(R.string.shonti_sub_match)
    val state by rememberUpdatedState(uiState)
    LaunchedEffect(episodeKey, uiState.isPlaying) {
        if (!uiState.isPlaying || uiState.isLive || episodeKey.isNullOrBlank() || shownFor == episodeKey) return@LaunchedEffect
        delay(4_000) // the player's own choice settles first
        val now = state
        if ((now.currentVideoId ?: now.title) != episodeKey) return@LaunchedEffect
        shownFor = episodeKey
        val addon = now.selectedAddonSubtitle
        text = when {
            addon != null && ShontiSubtitleMatch.isOurAi(addon) -> chosenAi
            addon != null -> {
                val name = addon.label?.let { ShontiSubtitleMatch.withoutPercent(it) }?.ifBlank { null } ?: addon.addonName
                val pct = ShontiSubtitleMatch.percent(addon.label)
                String.format(chosen, listOfNotNull(name, pct?.let { String.format(match, it) }).joinToString(" · "))
            }
            now.selectedSubtitleTrackIndex >= 0 -> String.format(chosen, builtIn)
            now.addonSubtitles.isNotEmpty() || now.subtitleTracks.isNotEmpty() -> none
            else -> null
        }
    }
    // Hide on its own clock. Inside the effect above, a pause, buffering or leaving the player flips isPlaying,
    // cancels that effect after the line was shown, and the line then stayed on screen for good (2026-12-12).
    LaunchedEffect(text) {
        if (text != null) {
            delay(5_000)
            text = null
        }
    }
    AnimatedVisibility(visible = text != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Box(
            Modifier.widthIn(max = 560.dp)
                .background(Color(0xCC10131C), RoundedCornerShape(10.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(text.orEmpty(), color = Color.White, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
