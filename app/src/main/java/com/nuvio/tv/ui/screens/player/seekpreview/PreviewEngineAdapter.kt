@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.tv.ui.screens.player.seekpreview

import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.seekpreview.engine.ServerPreviewTrack
import com.nuvio.tv.ui.screens.player.seekpreview.local.LocalPreviewSource

internal fun PlayerRuntimeController.serverPreview(source: LocalPreviewSource, durationMs: Long, onUnavailable: () -> Unit): ServerPreviewTrack? =
    ServerPreviewTrack.open(context, listOf(contentId, currentSeason, currentEpisode).joinToString("|"), durationMs,
        source.sourceKey, source.headers, previewServerSource(source.sourceKey)?.mediaSourceId, onUnavailable)

/** Pictures for an HLS stream, or null when this player is not showing one. */
internal fun PlayerRuntimeController.hlsPreview(source: LocalPreviewSource, durationMs: Long): ServerPreviewTrack? =
    if (!isHlsPreviewSource(source.sourceKey, currentStreamMimeType)) null
    else ServerPreviewTrack.openHls(context, listOf(contentId, currentSeason, currentEpisode).joinToString("|"), durationMs,
        source.sourceKey, source.headers)

internal fun isHlsPreviewSource(url: String, mimeType: String?): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return false
    if (mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8) return true
    val path = url.substringBefore('#').substringBefore('?').trimEnd('/').lowercase()
    return path.endsWith(".m3u8") || path.endsWith(".m3u")
}

internal fun previewSingleFileUrl(url: String): Boolean =
    com.nuvio.tv.ui.screens.player.seekpreview.engine.isThumbnailSource(url) &&
        !url.substringBefore('#').substringBefore('?').trimEnd('/').endsWith("/manifest", ignoreCase = true)

internal fun PlayerRuntimeController.previewDroppedFrames(): Int =
    _exoPlayer?.videoDecoderCounters?.droppedBufferCount ?: -1
