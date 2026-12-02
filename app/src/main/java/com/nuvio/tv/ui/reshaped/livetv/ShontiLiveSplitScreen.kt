package com.nuvio.tv.ui.reshaped.livetv

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.reshaped.livetv.LiveTvChannel

/**
 * ShontiNuvio: two channels side by side. ◀ ▶ choose which one is heard (its frame lights up), Back closes.
 * Each side is a Live TV preview player (lowest rendition an adaptive stream offers), so two decoders stay light.
 */
@Composable
internal fun ShontiLiveSplitScreen(channels: List<LiveTvChannel>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val players = remember(channels) { channels.take(2).map { LiveTvPreviewPlayer(context.applicationContext) } }
    var heard by remember { mutableIntStateOf(0) }
    DisposableEffect(players) { onDispose { players.forEach { it.release() } } }
    LaunchedEffect(players) {
        players.forEachIndexed { i, p ->
            p.soundEnabled = i == heard
            p.play(channels[i])
        }
    }
    LaunchedEffect(heard) { players.forEachIndexed { i, p -> p.soundEnabled = i == heard } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val focus = remember { players.map { FocusRequester() } }
        LaunchedEffect(Unit) { runCatching { focus[0].requestFocus() } }
        Row(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            players.forEachIndexed { i, player ->
                val shape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(16f / 9f)
                        .clip(shape)
                        .border(3.dp, if (heard == i) Color(0xFF1E5EFF) else Color.Transparent, shape)
                        .background(Color(0xFF111111))
                        .focusRequester(focus[i])
                        .onFocusChanged { if (it.isFocused) heard = i }
                        .focusable(),
                    contentAlignment = Alignment.Center,
                ) {
                    LiveTvLogo(url = channels[i].logoUrl, name = channels[i].name, width = 128.dp, height = 76.dp)
                    val textureView = remember { TextureView(context) }
                    DisposableEffect(textureView) {
                        player.attach(textureView)
                        onDispose { player.detach(textureView) }
                    }
                    AndroidView(
                        factory = { textureView },
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(player.aspectRatio, matchHeightConstraintsFirst = true),
                    )
                    Text(
                        text = (if (heard == i) "🔊 " else "") + channels[i].name,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
