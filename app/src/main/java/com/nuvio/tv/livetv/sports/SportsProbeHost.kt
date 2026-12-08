package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.sports.probe.SportsProbeResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * ShontiNuvio Sports port: NuvioTVLauncher checks a game's IPTV channels (does it play, which quality) before
 * offering them. Phase 1 of ShontiNuvio's Sports page shows games without IPTV channels, so nothing is checked.
 */
class SportsProbeHost @Inject constructor() {
    private val _results = MutableStateFlow<Map<String, SportsProbeResult>>(emptyMap())
    private val _blocked = MutableStateFlow(false)
    private val _rechecking = MutableStateFlow(false)

    internal val results: StateFlow<Map<String, SportsProbeResult>> get() = _results.asStateFlow()
    internal val blockedByPlayback: StateFlow<Boolean> get() = _blocked.asStateFlow()
    internal val rechecking: StateFlow<Boolean> get() = _rechecking.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    internal fun bind(owner: CoroutineScope): SportsProbeHost = this

    @Suppress("UNUSED_PARAMETER")
    internal fun open(id: String, candidates: List<LiveChannel>, automatic: Boolean) = Unit

    @Suppress("UNUSED_PARAMETER")
    internal fun close(id: String) = Unit

    @Suppress("UNUSED_PARAMETER")
    internal fun prioritize(keys: List<String>) = Unit

    @Suppress("UNUSED_PARAMETER")
    internal fun recheck(id: String): Boolean = false

    internal fun stop() = Unit

    internal suspend fun stopAndJoin() = Unit

    internal fun previewCheckResumption(): () -> Unit = {}

    @Suppress("UNUSED_PARAMETER")
    internal fun playbackGuard(candidate: LiveChannel, replay: Boolean = false): () -> Boolean = { true }
}
