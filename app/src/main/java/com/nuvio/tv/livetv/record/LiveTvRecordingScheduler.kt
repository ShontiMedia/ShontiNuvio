package com.nuvio.tv.livetv.record

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.sports.RecordingSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** ShontiNuvio Sports port: recordings are not part of ShontiNuvio, so nothing is ever scheduled. */
@Singleton
class LiveTvRecordingScheduler @Inject constructor() {
    private val _schedules = MutableStateFlow<List<RecordingSchedule>>(emptyList())
    val schedules: StateFlow<List<RecordingSchedule>> = _schedules.asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun add(channel: LiveChannel, program: EpgProgram, seriesId: String? = null): String = "Recording is not available"

    @Suppress("UNUSED_PARAMETER")
    fun cancel(id: String) = Unit
}
