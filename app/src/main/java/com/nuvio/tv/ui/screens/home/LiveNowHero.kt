package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.nuvio.tv.reshaped.livetv.LiveNowEntry
import com.nuvio.tv.ui.reshaped.livetv.LiveNowCard
import com.nuvio.tv.ui.reshaped.livetv.LiveNowVideo
import com.nuvio.tv.ui.reshaped.livetv.LiveTvLogo
import com.nuvio.tv.ui.reshaped.livetv.openLiveNow
import com.nuvio.tv.ui.reshaped.livetv.rememberLiveNowPreviewAllowed
import com.nuvio.tv.ui.reshaped.livetv.rememberLiveTvPreviewPlayer
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * ShontiNuvio: the Modern Home's picture while a channel of the "Live now" row is focused: its logo,
 * then the channel itself. Covers the last title's picture, under the same fades. Draws nothing for
 * any other row.
 */
@Composable
internal fun LiveNowHero(
    entry: () -> LiveNowEntry?,
    playing: () -> Boolean,
    isFullScreen: () -> Boolean,
    modifier: Modifier
) {
    val latestEntry by rememberUpdatedState(entry)
    val latestPlaying by rememberUpdatedState(playing)
    val shown by remember { derivedStateOf { latestEntry() } }
    val active by remember { derivedStateOf { latestPlaying() } }
    val current = shown ?: return
    val background = NuvioTheme.colors.Background
    Box(modifier = modifier.background(background), contentAlignment = Alignment.Center) {
        LiveTvLogo(url = current.channel.logoUrl, name = current.channel.name, width = 240.dp, height = 140.dp)
        if (rememberLiveNowPreviewAllowed()) {
            LiveNowVideo(rememberLiveTvPreviewPlayer(), current, playing = active, modifier = Modifier.fillMaxSize())
        }
    }
    ModernHeroGradientLayer(bgColor = background, isFullScreen = isFullScreen, modifier = modifier)
}

/** A "Live now" card in the Modern Home's rows, which move the focus themselves. */
@Composable
internal fun ModernLiveNowRowItem(
    entry: LiveNowEntry,
    rowKey: String,
    itemIndex: Int,
    requester: FocusRequester,
    targetFocusStore: TargetFocusStore,
    clock: State<Long>,
    onFocused: () -> Unit
) {
    val isCardFocusedRef = remember { booleanArrayOf(false) }
    FocusTargetClaimEffect(
        store = targetFocusStore,
        rowKey = rowKey,
        index = itemIndex,
        requester = requester,
        isCardFocusedRef = isCardFocusedRef
    )
    LiveNowCard(
        entry = entry,
        clock = clock,
        focusRequester = requester,
        onFocused = onFocused,
        onClick = { openLiveNow(entry) },
        modifier = Modifier.onFocusChanged { isCardFocusedRef[0] = it.isFocused }
    )
}
