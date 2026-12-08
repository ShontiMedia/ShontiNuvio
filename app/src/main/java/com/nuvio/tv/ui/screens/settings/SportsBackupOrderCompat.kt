package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.PlaylistSource

/** A quality's heading in a game's channel list. */
internal fun livetvQualityHeading(q: String, unknown: String): String = when (q) {
    "4K" -> "4K · UHD"
    "FHD" -> "FHD · 1080p"
    "HD" -> "HD · 720p"
    "SD" -> "SD"
    else -> unknown
}

/**
 * ShontiNuvio Sports port: NuvioTVLauncher's Channel Order page sorts a game's IPTV channels. Watching games
 * through IPTV is not part of ShontiNuvio's Sports page yet, so the page closes straight away.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun BackupOrderDialog(
    settings: LiveTvSettings,
    playlists: List<PlaylistSource>,
    addonNames: suspend () -> List<String>,
    groupNames: suspend (playlistId: String) -> List<String>,
    onUpdate: ((LiveTvSettings) -> LiveTvSettings) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) { onDismiss() }
}
