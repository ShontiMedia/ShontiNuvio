package com.nuvio.tv.ui.reshaped.netflix

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether Home uses the Netflix-style look. Purely visual; ShontiNuvio: on by default (a choice saved here or in the account wins). */
internal object NetflixUiPreferences {
    private const val PREFS = "nuvio_netflix_ui_settings"
    private const val KEY_ENABLED = "netflix_ui_enabled"
    private const val KEY_BILLBOARD_SIZE = "netflix_ui_billboard_size"

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _billboardSize = MutableStateFlow(NetflixBillboardSize.LARGE)
    val billboardSize: StateFlow<NetflixBillboardSize> = _billboardSize.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = prefs(context)
            _enabled.value = prefs.getBoolean(KEY_ENABLED, true)
            _billboardSize.value = NetflixBillboardSize.fromKey(prefs.getString(KEY_BILLBOARD_SIZE, null))
            loaded = true
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        _enabled.value = enabled
        loaded = true
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setBillboardSize(context: Context, size: NetflixBillboardSize) {
        ensureLoaded(context)
        _billboardSize.value = size
        prefs(context).edit().putString(KEY_BILLBOARD_SIZE, size.name).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The Netflix-style setting as Compose state, loaded on first use. */
@Composable
internal fun rememberNetflixUiEnabled(): Boolean {
    NetflixUiPreferences.ensureLoaded(LocalContext.current)
    val enabled by NetflixUiPreferences.enabled.collectAsState()
    return enabled
}

/**
 * ShontiNuvio: height of the big picture at the top of the Netflix-style Home. Smaller sizes show more of the rows
 * below it; the small one drops the synopsis so the title, the details line and the pill still fit.
 */
internal enum class NetflixBillboardSize(
    val height: Dp,
    val logoHeight: Dp,
    val synopsisLines: Int,
) {
    LARGE(height = 400.dp, logoHeight = 110.dp, synopsisLines = 3),
    MEDIUM(height = 320.dp, logoHeight = 88.dp, synopsisLines = 2),
    SMALL(height = 240.dp, logoHeight = 64.dp, synopsisLines = 0);

    companion object {
        fun fromKey(key: String?): NetflixBillboardSize = entries.firstOrNull { it.name == key } ?: LARGE
    }
}

/** The billboard size as Compose state, loaded on first use. */
@Composable
internal fun rememberNetflixBillboardSize(): NetflixBillboardSize {
    NetflixUiPreferences.ensureLoaded(LocalContext.current)
    val size by NetflixUiPreferences.billboardSize.collectAsState()
    return size
}
