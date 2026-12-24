package com.nuvio.app.features.livetv

import com.nuvio.app.features.player.PlaybackDrm

data class LiveTvChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String? = null,
    val group: String? = null,
    val playlistId: String? = null,
    val playlistName: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val streamType: String? = null,
    val stalkerCommand: String? = null,
    val epgId: String? = null,
    val drm: PlaybackDrm? = null,
    /** ShontiNuvio: set when the provider keeps the channel's past programmes. */
    val catchup: LiveTvCatchup? = null,
)

data class LiveTvEpgProgram(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
    val category: String? = null,
) {
    fun isAiringAt(timeMillis: Long): Boolean = timeMillis in startMillis until endMillis

    fun progressAt(timeMillis: Long): Float {
        val duration = endMillis - startMillis
        if (duration <= 0L) return 0f
        return ((timeMillis - startMillis).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }
}

data class LiveTvEpgSource(
    val id: String,
    val name: String,
    val url: String,
    val isEnabled: Boolean = true,
)

data class LiveTvStalkerSettings(
    val portalUrl: String = "",
    val macAddress: String = "",
    val username: String = "",
    val password: String = "",
    val isEnabled: Boolean = true,
) {
    val isConfigured: Boolean get() = portalUrl.isNotBlank() && macAddress.isNotBlank()
}

data class LiveTvXtreamSettings(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val isEnabled: Boolean = true,
    /** ShontiNuvio: other addresses of the same provider, for when [serverUrl] is down (see [LiveTvXtreamHosts]). */
    val backupServers: List<String> = emptyList(),
) {
    val isConfigured: Boolean get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
}

enum class LiveTvPlaylistType {
    Url,
    LocalFile,
}

data class LiveTvPlaylist(
    val id: String,
    val name: String,
    val type: LiveTvPlaylistType,
    val source: String,
    val isEnabled: Boolean = true,
)

data class LiveTvUiState(
    val playlistUrl: String = "",
    val playlists: List<LiveTvPlaylist> = emptyList(),
    val stalkerSettings: LiveTvStalkerSettings = LiveTvStalkerSettings(),
    val xtreamSettings: LiveTvXtreamSettings = LiveTvXtreamSettings(),
    /** Shonti: the channels people see: [allChannels] without hidden categories (favourites always stay). */
    val channels: List<LiveTvChannel> = emptyList(),
    /** Shonti: every loaded channel, hidden categories included (for the categories editor). */
    val allChannels: List<LiveTvChannel> = emptyList(),
    /** Shonti: categories the viewer turned off ("" = uncategorised). Their channels leave the list, guide and zapping. */
    val hiddenGroups: Set<String> = emptySet(),
    val favoriteChannelIds: Set<String> = emptySet(),
    val lastWatchedChannelId: String? = null,
    val recentChannelIds: List<String> = emptyList(),
    val isChannelGridEnabled: Boolean = false,
    val isNavigationEnabled: Boolean = true,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val epgSources: List<LiveTvEpgSource> = emptyList(),
    val isEpgAutoDetectEnabled: Boolean = true,
    val epgPrograms: Map<String, List<LiveTvEpgProgram>> = emptyMap(),
    val isEpgLoading: Boolean = false,
    val epgErrorMessage: String? = null,
) {
    val hasPlaylist: Boolean
        get() = playlists.isNotEmpty() || playlistUrl.isNotBlank() ||
            stalkerSettings.isConfigured || xtreamSettings.isConfigured

    val showInNavigation: Boolean
        get() = hasPlaylist && isNavigationEnabled

    /** Sets the loaded channels; [channels] becomes those whose category is not hidden. */
    fun withAllChannels(all: List<LiveTvChannel>): LiveTvUiState =
        copy(allChannels = all, channels = shownLiveTvChannels(all, hiddenGroups, favoriteChannelIds))
}

/** The category key a channel is hidden by: its group, or "" when it has none. */
fun liveTvGroupKey(channel: LiveTvChannel): String = channel.group?.trim().orEmpty()

internal fun shownLiveTvChannels(
    all: List<LiveTvChannel>,
    hiddenGroups: Set<String>,
    favoriteIds: Set<String>,
): List<LiveTvChannel> =
    if (hiddenGroups.isEmpty()) all else all.filter { liveTvGroupKey(it) !in hiddenGroups || it.id in favoriteIds }
