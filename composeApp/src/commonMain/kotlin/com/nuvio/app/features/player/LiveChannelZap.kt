package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.LiveTvZapList
import com.nuvio.app.shonti.heEn

internal fun previousChannelLabel(): String = heEn("הערוץ הקודם", "Previous channel")
internal fun nextChannelLabel(): String = heEn("הערוץ הבא", "Next channel")

/** ShontiNuvio: moves [step] channels along the list the channel was picked from. */
internal fun PlayerScreenRuntime.zapLiveChannel(step: Int) {
    // Quick presses count from the channel already on its way, not from the one still on screen.
    val fromId = pendingLiveChannelId ?: activeVideoId ?: return
    LiveTvZapList.neighbour(LiveTvRepository.uiState.value.channels, fromId, step)?.let(::switchToLiveChannel)
}

/** Whether the channel on screen is one of several in the Live TV list (a Telegram broadcast is not). */
@Composable
internal fun PlayerScreenRuntime.rememberCanZapLiveChannels(): Boolean {
    val liveTvState by LiveTvRepository.uiState.collectAsStateWithLifecycle()
    val channels = liveTvState.channels
    val channelId = activeVideoId
    val live = isLiveTvPlayback
    return remember(channels, channelId, live) {
        live && channels.size > 1 && channels.any { it.id == channelId }
    }
}

/** The arrows shown over the loading and error screens, which cover the regular controls. */
@Composable
internal fun LiveChannelZapBar(
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    metrics: PlayerLayoutMetrics,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier.windowInsetsPadding(playerTimelineBottomInsets(metrics)),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            ZapButton(Icons.Rounded.SkipPrevious, previousChannelLabel(), onPrevious)
            ZapButton(Icons.Rounded.SkipNext, nextChannelLabel(), onNext)
        }
    }
}

@Composable
private fun ZapButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = Color.White,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.16f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(10.dp)
            .size(32.dp),
    )
}
