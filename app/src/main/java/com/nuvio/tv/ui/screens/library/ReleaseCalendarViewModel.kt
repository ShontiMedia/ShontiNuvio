package com.nuvio.tv.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.isEpisodeReleaseAired
import com.nuvio.tv.core.util.parseEpisodeReleaseLocalDate
import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** One dated release on the calendar: a saved movie or one episode of a saved series. */
data class ReleaseCalendarEvent(
    val key: String,
    val date: LocalDate,
    val entry: LibraryEntry,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val imageUrl: String? = null,
    val isAvailable: Boolean
) {
    val isEpisode: Boolean get() = season != null || episode != null
}

data class ReleaseCalendarUiState(
    val events: List<ReleaseCalendarEvent> = emptyList(),
    val isLoading: Boolean = true,
    val checkedCount: Int = 0,
    val totalToCheck: Int = 0,
    val failedCount: Int = 0
)

/**
 * Shonti: the TV version of the phone Library calendar. Builds dated releases from the saved
 * library: every dated episode of saved series (from their meta) and saved movies with an exact
 * release date. Results are kept per profile for a few hours, so opening the screen again is instant.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class ReleaseCalendarViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val metaRepository: MetaRepository,
    private val profileManager: ProfileManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReleaseCalendarUiState())
    val uiState: StateFlow<ReleaseCalendarUiState> = _uiState.asStateFlow()

    private var latestItems: List<LibraryEntry> = emptyList()
    private var buildJob: Job? = null
    private var buildingKey: String? = null

    init {
        viewModelScope.launch {
            combine(libraryRepository.libraryItems, profileManager.activeProfileId) { items, profileId ->
                items to profileId
            }
                .debounce(300)
                .collect { (items, profileId) ->
                    latestItems = items
                    start(items, profileId, force = false)
                }
        }
    }

    fun refresh() {
        start(latestItems, profileManager.activeProfileId.value, force = true)
    }

    private fun start(items: List<LibraryEntry>, profileId: Int, force: Boolean) {
        val signature = signatureOf(items)
        val cacheKey = "$profileId|$signature"
        val cached = cache[cacheKey]
        if (!force && cached != null && System.currentTimeMillis() - cached.builtAtMs < CACHE_TTL_MS) {
            buildJob?.cancel()
            _uiState.value = ReleaseCalendarUiState(
                events = cached.events,
                isLoading = false,
                failedCount = cached.failedCount
            )
            return
        }
        // The library re-emits while it syncs: the same items are already being built, so let that build finish.
        if (!force && buildingKey == cacheKey && buildJob?.isActive == true) return
        buildJob?.cancel()
        buildingKey = cacheKey
        // Shonti: off the main thread. Every answer re-sorts all events, which janked the remote on big libraries.
        buildJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val result = build(items)
            cache[cacheKey] = CachedCalendar(result.first, result.second, System.currentTimeMillis())
        }
    }

    private suspend fun build(items: List<LibraryEntry>): Pair<List<ReleaseCalendarEvent>, Int> {
        val today = LocalDate.now()
        val minDate = today.minusMonths(MONTHS_BACK).withDayOfMonth(1)
        val maxDate = today.plusMonths(MONTHS_AHEAD)
        val inRange: (LocalDate) -> Boolean = { !it.isBefore(minDate) && !it.isAfter(maxDate) }

        val unique = items.distinctBy { "${it.type.lowercase()}:${it.id}" }
        val directEvents = unique
            .filterNot { it.isCalendarSeries() }
            .mapNotNull { entry -> entry.exactReleaseDate()?.takeIf(inRange)?.let { entry.movieEvent(it, today) } }
        val directKeys = directEvents.mapTo(HashSet()) { "${it.entry.type.lowercase()}:${it.entry.id}" }
        val toFetch = unique.filter { entry ->
            entry.isCalendarSeries() ||
                ("${entry.type.lowercase()}:${entry.id}" !in directKeys && entry.mayBeUpcomingMovie(today))
        }

        val collected = ConcurrentHashMap<String, ReleaseCalendarEvent>()
        directEvents.forEach { collected[it.key] = it }
        _uiState.value = ReleaseCalendarUiState(
            events = collected.values.sortedForCalendar(),
            isLoading = toFetch.isNotEmpty(),
            totalToCheck = toFetch.size
        )
        if (toFetch.isEmpty()) return collected.values.sortedForCalendar() to 0

        var failed = 0
        var checked = 0
        val permits = Semaphore(FETCH_CONCURRENCY)
        coroutineScope {
            toFetch.map { entry ->
                async {
                    val meta = permits.withPermit { fetchMeta(entry) }
                    val newEvents = when {
                        meta == null -> emptyList()
                        entry.isCalendarSeries() -> meta.episodeEvents(entry, today).filter { inRange(it.date) }
                        else -> listOfNotNull(
                            parseEpisodeReleaseLocalDate(meta.released)?.takeIf(inRange)?.let { date ->
                                entry.movieEvent(date, today, meta)
                            }
                        )
                    }
                    synchronized(collected) {
                        if (meta == null) failed++
                        checked++
                        newEvents.forEach { collected[it.key] = it }
                        val snapshot = collected.values.sortedForCalendar()
                        _uiState.update {
                            it.copy(
                                events = snapshot,
                                checkedCount = checked,
                                totalToCheck = toFetch.size,
                                failedCount = failed
                            )
                        }
                    }
                }
            }.awaitAll()
        }
        val finalEvents = collected.values.sortedForCalendar()
        _uiState.update { it.copy(events = finalEvents, isLoading = false) }
        return finalEvents to failed
    }

    private suspend fun fetchMeta(entry: LibraryEntry): Meta? = try {
        withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            val result = metaRepository.getMetaFromAllAddons(
                type = entry.type,
                id = entry.id,
                sourceAddonBaseUrl = entry.addonBaseUrl
            ).first { it !is NetworkResult.Loading }
            (result as? NetworkResult.Success)?.data
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        null
    }

    private data class CachedCalendar(
        val events: List<ReleaseCalendarEvent>,
        val failedCount: Int,
        val builtAtMs: Long
    )

    companion object {
        private const val FETCH_CONCURRENCY = 4
        private const val FETCH_TIMEOUT_MS = 20_000L
        private const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L
        private const val MONTHS_BACK = 3L
        private const val MONTHS_AHEAD = 18L

        /** Per profile + library contents. Lives as long as the app process. */
        private val cache = ConcurrentHashMap<String, CachedCalendar>()

        private fun signatureOf(items: List<LibraryEntry>): String =
            items.map { "${it.type}:${it.id}" }.sorted().joinToString(",").hashCode().toString()
    }
}

private val EXACT_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}")

internal fun LibraryEntry.isCalendarSeries(): Boolean = when (type.lowercase()) {
    "series", "tv", "show", "tvshow", "anime" -> true
    else -> false
}

private fun LibraryEntry.exactReleaseDate(): LocalDate? {
    val raw = releaseInfo?.trim().orEmpty()
    if (!EXACT_DATE.containsMatchIn(raw)) return null
    return parseEpisodeReleaseLocalDate(raw)
}

/** A movie worth looking up: no exact date saved, and the year (if any) is this year or later. */
private fun LibraryEntry.mayBeUpcomingMovie(today: LocalDate): Boolean {
    if (!type.equals("movie", ignoreCase = true)) return false
    val year = releaseInfo?.trim()?.take(4)?.toIntOrNull() ?: return true
    return year >= today.year
}

private fun LibraryEntry.movieEvent(date: LocalDate, today: LocalDate, meta: Meta? = null) = ReleaseCalendarEvent(
    key = "item:${type.lowercase()}:$id",
    date = date,
    entry = this,
    title = name,
    imageUrl = landscapePoster ?: background ?: meta?.background ?: poster,
    isAvailable = !date.isAfter(today)
)

private fun Meta.episodeEvents(entry: LibraryEntry, today: LocalDate): List<ReleaseCalendarEvent> =
    videos.mapNotNull { video ->
        val date = parseEpisodeReleaseLocalDate(video.released) ?: return@mapNotNull null
        val season = video.season?.takeIf { it > 0 }
        val episode = video.episode?.takeIf { it > 0 }
        if (video.season == 0) return@mapNotNull null // specials: dates are often guesses
        ReleaseCalendarEvent(
            key = "episode:${entry.id}:${video.season ?: 0}:${video.episode ?: video.id}",
            date = date,
            entry = entry,
            title = entry.name,
            season = season,
            episode = episode,
            episodeTitle = video.title.takeIf { it.isNotBlank() },
            imageUrl = video.thumbnail ?: entry.landscapePoster ?: entry.background ?: background ?: entry.poster,
            isAvailable = isEpisodeReleaseAired(video.released) ?: !date.isAfter(today)
        )
    }

private fun Collection<ReleaseCalendarEvent>.sortedForCalendar(): List<ReleaseCalendarEvent> =
    sortedWith(
        compareBy<ReleaseCalendarEvent> { it.date }
            .thenBy { it.title.lowercase() }
            .thenBy { it.season ?: 0 }
            .thenBy { it.episode ?: 0 }
    )
