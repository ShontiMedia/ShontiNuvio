package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** ShontiNuvio Sports port: the channels Sports may match games to (none in phase 1). */
@Singleton
class LiveTvChannelStore @Inject constructor() {
    private val _display = MutableStateFlow<List<LiveChannel>>(emptyList())
    val displayChannels: StateFlow<List<LiveChannel>> = _display.asStateFlow()
}
