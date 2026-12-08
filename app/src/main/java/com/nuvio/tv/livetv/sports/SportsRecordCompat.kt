package com.nuvio.tv.livetv.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// ShontiNuvio: recordings are not part of ShontiNuvio's Live TV, so the Sports page never schedules one. This keeps
// the ported page's calls (NuvioTVLauncher's SportsRecord.kt) with nothing recorded.

/** A recording set from Sports (never made in ShontiNuvio). */
data class RecordingSchedule(val id: String, val title: String, val startMs: Long)

internal object SportsRecordings {
    const val EARLY_MS = 5 * 60_000L
    val LENGTHS = (2..12).map { it * 30 }

    private val _scheduled = MutableStateFlow<List<RecordingSchedule>>(emptyList())
    val scheduled: StateFlow<List<RecordingSchedule>> = _scheduled.asStateFlow()
    fun update(list: List<RecordingSchedule>) { _scheduled.value = list }
    fun forEvent(ev: SportsEvent, list: List<RecordingSchedule> = _scheduled.value): RecordingSchedule? = null
    fun defaultLength(ev: SportsEvent): Int = 120
    fun label(minutes: Int): String = "%d:%02d".format(minutes / 60, minutes % 60)
}

@Composable
internal fun isRecording(ev: SportsEvent): Boolean = false

@Composable
internal fun RecordDialog(
    ev: SportsEvent,
    matches: List<ChannelMatch>,
    padding: Pair<Int, Int>,
    use24h: Boolean,
    hideScores: Boolean,
    onRecord: (ChannelMatch, Int) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) { onDismiss() }
}

@Composable
internal fun RecBadge() = SportsBadge("● REC", Color(0xFFE53935), Color.White)
