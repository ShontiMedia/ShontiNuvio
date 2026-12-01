package com.nuvio.tv.reshaped.livetv

import com.nuvio.tv.features.telegram.live.TelegramLive
import com.nuvio.tv.features.telegram.live.TelegramLiveServer

/**
 * ShontiNuvio: the viewer's Telegram live broadcasts as a Live TV source. It is made on this device whenever
 * Telegram is signed in (see [TelegramLive]) and is never saved or synced: its playlist lives on 127.0.0.1.
 */
internal val LiveTvSource.isTelegramLive: Boolean
    get() = id == TelegramLive.SOURCE_ID

internal fun telegramLiveSource(): LiveTvSource? =
    if (runCatching { TelegramLive.isShownInLiveTv }.getOrDefault(false)) {
        LiveTvSource(TelegramLive.SOURCE_ID, LiveTvSourceType.M3u, TelegramLiveServer.playlistUrl, name = TelegramLive.GROUP)
    } else null

/** [this] with the Telegram source last when Telegram is signed in. */
internal fun List<LiveTvSource>.withTelegramLive(): List<LiveTvSource> {
    val own = filterNot { it.isTelegramLive }
    return telegramLiveSource()?.let { own + it } ?: own
}
