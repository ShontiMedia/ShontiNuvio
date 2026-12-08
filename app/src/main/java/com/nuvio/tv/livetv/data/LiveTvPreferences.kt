package com.nuvio.tv.livetv.data

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.model.PlaylistSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio Sports port: what the Sports page saves. NuvioTVLauncher keeps it with its Live TV settings; here the
 * Sports settings and each profile's teams are kept in their own small store, and Live TV's own settings are the
 * defaults (ShontiNuvio's Live TV keeps its settings elsewhere).
 */
@Singleton
class LiveTvPreferences @Inject constructor(
    @ApplicationContext context: Context,
    private val profileManager: ProfileManager,
) {
    private val store = context.getSharedPreferences("shonti_sports", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(LiveTvSettings())
    val settings: StateFlow<LiveTvSettings> = _settings.asStateFlow()

    private val _userState = MutableStateFlow(LiveUserState())
    val userState: StateFlow<LiveUserState> = _userState.asStateFlow()

    private val _playlists = MutableStateFlow<List<PlaylistSource>>(emptyList())
    val playlists: StateFlow<List<PlaylistSource>> = _playlists.asStateFlow()

    val currentProfile: Int get() = profileManager.activeProfileId.value

    private val sportsJson = MutableStateFlow(store.getString(KEY_SETTINGS, null))
    private val mineJson = MutableStateFlow(readMine())

    /** Sports settings and channel fixes (JSON, read by the Sports page). */
    val sportsSettingsJson: Flow<String?> = sportsJson.asStateFlow()

    /** What this profile follows in Sports (JSON). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sportsMineJson: Flow<String?> = profileManager.activeProfileId
        .flatMapLatest { id -> mineJson.map { it[id] } }
        .distinctUntilChanged()

    private fun readMine(): Map<Int, String> =
        store.all.mapNotNull { (k, v) ->
            if (!k.startsWith(KEY_MINE)) null else k.removePrefix(KEY_MINE).toIntOrNull()?.let { id -> (v as? String)?.let { id to it } }
        }.toMap()

    suspend fun editSportsSettings(transform: (String?) -> String) {
        val next = transform(sportsJson.value)
        store.edit().putString(KEY_SETTINGS, next).apply()
        sportsJson.value = next
    }

    suspend fun editSportsMine(transform: (String?) -> String) {
        val id = currentProfile
        val next = transform(mineJson.value[id])
        store.edit().putString(KEY_MINE + id, next).apply()
        mineJson.update { it + (id to next) }
    }

    suspend fun updateSettings(transform: (LiveTvSettings) -> LiveTvSettings) {
        _settings.update(transform)
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun recordWatched(key: String, addToRecent: Boolean = true) = Unit

    private companion object {
        const val KEY_SETTINGS = "sports_settings"
        const val KEY_MINE = "sports_mine_"
    }
}
