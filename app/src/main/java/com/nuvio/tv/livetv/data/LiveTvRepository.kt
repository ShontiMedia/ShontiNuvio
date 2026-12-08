package com.nuvio.tv.livetv.data

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.model.LiveChannel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class LiveTvStatus(
    val loading: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    val quiet: Boolean = false,
    val silent: Boolean = false
)

/**
 * ShontiNuvio Sports port: in NuvioTVLauncher this loads the user's IPTV playlists. Here the playlists are
 * ShontiNuvio's own Live TV sources: the channels Live TV shows are handed to Sports (see [ShontiLiveTvBridge]).
 * Live TV lets go of its channels when nothing uses them for a while; Sports holds them only while it listens.
 */
@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val live = com.nuvio.tv.reshaped.livetv.LiveTvRepository

    private val _status = MutableStateFlow(LiveTvStatus(loadedOnce = true))
    val status: StateFlow<LiveTvStatus> = _status.asStateFlow()

    /** Goes up when Live TV's guide is read again: Sports then looks for game channels again. */
    val guideGeneration: StateFlow<Int> = live.uiState
        .map { it.guideVersion }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 120_000), 0)

    val channels: StateFlow<List<LiveChannel>> = live.uiState
        .distinctUntilChanged { a, b -> a.shownChannels === b.shownChannels && a.sources === b.sources }
        .map { ShontiLiveTvBridge.convert(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 120_000), emptyList())

    /** The profile Live TV is loaded for (the player route needs it). */
    val profileId: Int get() = profileManager.activeProfileId.value

    @Suppress("UNUSED_PARAMETER")
    fun ensureLoaded(updateCheckDelayMs: Long = 0L) {
        scope.launch { runCatching { live.ensureLoaded(context, profileManager.activeProfileId.value) } }
    }

    fun guideReadBusy(): Boolean = false
}
