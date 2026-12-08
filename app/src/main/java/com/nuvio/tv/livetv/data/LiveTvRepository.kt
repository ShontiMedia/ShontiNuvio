package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * ShontiNuvio Sports port: in NuvioTVLauncher this loads the user's IPTV playlists for Live TV and Sports.
 * ShontiNuvio's Live TV has its own loader; the Sports page (phase 1) uses no IPTV channels, so this reports
 * "loaded, no channels".
 */
@Singleton
class LiveTvRepository @Inject constructor() {
    private val _status = MutableStateFlow(LiveTvStatus(loadedOnce = true))
    val status: StateFlow<LiveTvStatus> = _status.asStateFlow()

    private val _guideGeneration = MutableStateFlow(0)
    val guideGeneration: StateFlow<Int> = _guideGeneration.asStateFlow()

    private val _channels = MutableStateFlow<List<LiveChannel>>(emptyList())
    val channels: StateFlow<List<LiveChannel>> = _channels.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun ensureLoaded(updateCheckDelayMs: Long = 0L) = Unit

    fun guideReadBusy(): Boolean = false
}
