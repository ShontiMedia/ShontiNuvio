package com.nuvio.tv.shonti

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ShontiNuvio (owner 2026-12-08): side menu tabs each profile can hide (Sports, Telegram). Shown unless the profile
 * turned them off; kept on this TV, per profile id. Sports must also be on for the TV (its own toggle), and Telegram
 * connected, for the tab to show.
 */
object ShontiMenuTabs {
    const val SPORTS = "sports"
    const val TELEGRAM = "telegram"
    const val MUSIC = "music"

    private const val PREFS = "shonti_menu_tabs"
    private const val KEY_PREFIX = "hidden_"

    private val _hidden = MutableStateFlow<Map<Int, Set<String>>>(emptyMap())
    @Volatile private var loaded = false

    /** Profile id to the tabs it hides. */
    fun hiddenFlow(context: Context): StateFlow<Map<Int, Set<String>>> {
        load(context)
        return _hidden.asStateFlow()
    }

    fun setShown(context: Context, profileId: Int, tab: String, shown: Boolean) {
        load(context)
        val current = _hidden.value[profileId].orEmpty()
        val updated = if (shown) current - tab else current + tab
        prefs(context).edit().putStringSet("$KEY_PREFIX$profileId", updated).apply()
        _hidden.value = _hidden.value + (profileId to updated)
    }

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val map = HashMap<Int, Set<String>>()
            for ((key, value) in prefs(context).all) {
                val id = key.removePrefix(KEY_PREFIX).toIntOrNull() ?: continue
                map[id] = (value as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            }
            _hidden.value = map
            loaded = true
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The active profile's id, or null before the app knows it. */
@Composable
fun rememberActiveProfileId(): Int? {
    val context = LocalContext.current
    val service = remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java)
                .shontiBuildService()
        }.getOrNull()
    } ?: return null
    val id by service.activeProfileIdFlow.collectAsState()
    return id
}

/** Whether the active profile shows [tab] in the side menu. */
@Composable
fun rememberMenuTabShown(tab: String): Boolean {
    val context = LocalContext.current
    val id = rememberActiveProfileId() ?: return true
    val hidden by ShontiMenuTabs.hiddenFlow(context).collectAsState()
    return tab !in hidden[id].orEmpty()
}
