package com.nuvio.app.features.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_no_subtitles_found
import org.jetbrains.compose.resources.getString

object SubtitleRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _addonSubtitles = MutableStateFlow<List<AddonSubtitle>>(emptyList())
    val addonSubtitles: StateFlow<List<AddonSubtitle>> = _addonSubtitles.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadingProgress = MutableStateFlow<SubtitleLoadingProgress?>(null)
    internal val loadingProgress: StateFlow<SubtitleLoadingProgress?> = _loadingProgress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var activeFetchJob: Job? = null

    private var shontiSearchJob: Job? = null
    private val _shontiSearching = MutableStateFlow(false)
    /** True while the in-player Shonti Hebrew search runs. */
    val shontiSearching: StateFlow<Boolean> = _shontiSearching.asStateFlow()

    /** ShontiNuvio: adds every Hebrew subtitle shonti-nuvio.dev knows for this video to the list. */
    fun searchShontiHebrew(type: String, videoId: String, filename: String?) {
        val url = ShontiHebrewSubtitleSearch.url(type, videoId, filename) ?: return
        if (shontiSearchJob?.isActive == true) return
        shontiSearchJob = scope.launch {
            _shontiSearching.value = true
            try {
                val request = SubtitleAddonRequest(
                    url = url,
                    addonId = ShontiHebrewSubtitleSearch.ADDON_ID,
                    addonName = ShontiHebrewSubtitleSearch.ADDON_NAME,
                )
                val found = loadAddonSubtitles(listOf(request))
                if (found.isNotEmpty()) {
                    _addonSubtitles.update { current ->
                        val known = current.mapTo(HashSet()) { it.url }
                        current + found.filter { it.url !in known }
                    }
                    _error.value = null
                }
            } finally {
                _shontiSearching.value = false
            }
        }
    }

    /** ShontiNuvio: points one subtitle at a new URL (the finished Hebrew file after an embedded-track translation). */
    fun replaceSubtitleUrl(oldUrl: String, newUrl: String) {
        _addonSubtitles.update { list -> list.map { if (it.url == oldUrl) it.copy(url = newUrl) else it } }
    }

    fun fetchAddonSubtitles(
        type: String,
        videoId: String,
        extras: SubtitleRequestExtras? = null,
    ) {
        activeFetchJob?.cancel()
        _loadingProgress.value = null
        activeFetchJob = scope.launch {
            executeSubtitleFetch(type, videoId, extras)
        }
    }

    /**
     * Like [fetchAddonSubtitles], but first computes the OpenSubtitles video hash
     * when the stream extras do not already contain one.
     */
    fun fetchAddonSubtitlesWithHashComputation(
        type: String,
        videoId: String,
        extras: SubtitleRequestExtras?,
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
        onExtrasUpdated: (SubtitleRequestExtras) -> Unit,
    ) {
        activeFetchJob?.cancel()
        _loadingProgress.value = null
        activeFetchJob = scope.launch {
            _isLoading.value = true
            _error.value = null
            _addonSubtitles.value = emptyList()

            val enrichedExtras = try {
                val hashResult = computeVideoHash(sourceUrl, sourceHeaders)
                if (hashResult != null) {
                    val (hash, fileSize) = hashResult
                    val updated = (extras ?: SubtitleRequestExtras()).copy(
                        videoHash = hash,
                        videoSize = extras?.videoSize ?: fileSize,
                    )
                    onExtrasUpdated(updated)
                    updated
                } else extras
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                extras
            }

            executeSubtitleLoad(type, videoId, enrichedExtras)
        }
    }

    fun clear() {
        activeFetchJob?.cancel()
        shontiSearchJob?.cancel()
        _loadingProgress.value = null
        _addonSubtitles.value = emptyList()
        _isLoading.value = false
        _error.value = null
    }

    private suspend fun executeSubtitleFetch(
        type: String,
        videoId: String,
        extras: SubtitleRequestExtras?,
    ) {
        _isLoading.value = true
        _error.value = null
        _addonSubtitles.value = emptyList()
        executeSubtitleLoad(type, videoId, extras)
    }

    private suspend fun executeSubtitleLoad(
        type: String,
        videoId: String,
        extras: SubtitleRequestExtras?,
    ) {
        val requests = addonSubtitleRequests(type, videoId, extras)
        if (requests.isEmpty()) {
            _isLoading.value = false
            return
        }

        _loadingProgress.value = SubtitleLoadingProgress(total = requests.size)
        val addonOrder = requests.map { it.addonName }.distinct().withIndex().associate { (index, name) -> name to index }
        val ordered = loadAddonSubtitles(requests) { request, subtitles ->
            _addonSubtitles.update { current ->
                (current + subtitles).sortedBy { addonOrder[it.addonName] ?: Int.MAX_VALUE }
            }
            _loadingProgress.update { progress ->
                progress?.copy(completed = progress.completed + 1, addonName = request.addonName)
            }
        }

        _addonSubtitles.value = ordered
        if (_addonSubtitles.value.isEmpty()) {
            _error.value = getString(Res.string.compose_player_no_subtitles_found)
        }
        _isLoading.value = false
    }
}

internal data class SubtitleLoadingProgress(
    val total: Int,
    val completed: Int = 0,
    val addonName: String? = null,
)
