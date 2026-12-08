package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** ShontiNuvio Sports port: the channels Sports may match games to: the ones Live TV shows. */
@Singleton
class LiveTvChannelStore @Inject constructor(repository: LiveTvRepository) {
    val displayChannels: StateFlow<List<LiveChannel>> = repository.channels
}
