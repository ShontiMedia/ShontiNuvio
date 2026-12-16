@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.reshaped.livetv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.reshaped.livetv.LiveTvReplayResume
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * ShontiNuvio: "continue from 23:10 or from the start?" for a past programme the viewer stopped
 * partway through (see [LiveTvReplayResume]). Back plays nothing new; what played stays.
 */
@Composable
internal fun LiveTvReplayResumeDialog(state: LiveTvPlayerState) {
    val offer = state.resumeOffer ?: return
    val continueFocus = remember(offer) { FocusRequester() }
    LaunchedEffect(offer) { runCatching { continueFocus.requestFocus() } }
    NuvioDialog(
        onDismiss = state::dismissResume,
        title = offer.programme.title,
        subtitle = stringResource(R.string.live_tv_resume_question),
        width = 560.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, Alignment.End),
        ) {
            ResumeButton(
                text = stringResource(R.string.live_tv_resume_continue, LiveTvReplayResume.formatOffset(offer.programme, offer.atMs)),
                modifier = Modifier.focusRequester(continueFocus),
                onClick = { state.answerResume(continueFromSaved = true) },
            )
            ResumeButton(
                text = stringResource(R.string.live_tv_resume_start),
                onClick = { state.answerResume(continueFromSaved = false) },
            )
        }
    }
}


@Composable
private fun ResumeButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            contentColor = NuvioTheme.colors.TextPrimary,
        ),
    ) {
        Text(text)
    }
}
