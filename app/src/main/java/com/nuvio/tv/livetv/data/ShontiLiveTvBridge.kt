package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.reshaped.livetv.LiveTvChannel
import com.nuvio.tv.reshaped.livetv.LiveTvUiState

/**
 * ShontiNuvio Sports port: the Sports page works on NuvioTVLauncher's channel model ([LiveChannel]); ShontiNuvio's
 * Live TV lists [LiveTvChannel]. This turns the channels Live TV shows (hidden categories and channels left out)
 * into the Sports model, and finds the Live TV channel again when one is watched full screen.
 * A channel's key is its stream URL, which is also Live TV's identity for it.
 */
internal object ShontiLiveTvBridge {

    @Volatile private var byKey: Map<String, LiveTvChannel> = emptyMap()

    /** Every listed channel, by Sports channel key. */
    fun all(): Map<String, LiveTvChannel> = byKey

    /** The Live TV channel behind a Sports channel key, if it is still listed. */
    fun channelFor(key: String): LiveTvChannel? = byKey[key]
        // Sports' channel list isn't being kept (nothing on screen uses it): look in Live TV's own list.
        ?: com.nuvio.tv.reshaped.livetv.LiveTvRepository.uiState.value.channels.firstOrNull { it.streamUrl == key }

    fun convert(state: LiveTvUiState): List<LiveChannel> {
        val names = state.sources.associate { it.id to (it.name.ifBlank { it.id }) }
        val out = ArrayList<LiveChannel>(state.shownChannels.size)
        val keys = HashMap<String, LiveTvChannel>(state.shownChannels.size * 2)
        state.shownChannels.forEachIndexed { i, c ->
            if (c.streamUrl.isBlank() || keys.containsKey(c.streamUrl)) return@forEachIndexed
            keys[c.streamUrl] = c
            out += LiveChannel(
                key = c.streamUrl,
                sourceId = c.sourceId,
                sourceName = names[c.sourceId].orEmpty(),
                name = c.name,
                tvgId = c.tvgId,
                tvgName = c.tvgName,
                logo = state.logoFor(c),
                groupId = c.sourceId + "|" + c.group,
                group = c.group,
                number = i + 1,
                url = c.streamUrl,
                headers = c.headers,
                autoNumber = true,
            )
        }
        byKey = keys
        return out
    }
}
