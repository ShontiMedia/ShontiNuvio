package com.nuvio.tv.shonti.sports

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import com.nuvio.tv.R
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.ui.navigation.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ShontiNuvio's Sports page (scores, schedules, tables and your teams), ported from NuvioTVLauncher. Off by
 * default: the toggle in Settings shows it in the side menu and starts its background updates.
 */
object ShontiSports {
    private const val PREFS = "shonti_sports_toggle"
    private const val KEY_ENABLED = "enabled"

    private val _enabled = MutableStateFlow<Boolean?>(null)

    fun enabledFlow(context: Context): StateFlow<Boolean?> {
        if (_enabled.value == null) _enabled.value = isEnabled(context)
        return _enabled.asStateFlow()
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
    }
}

/** The Sports toggle as Compose state. */
@Composable
fun rememberSportsEnabled(): Boolean {
    val context = LocalContext.current
    val enabled by ShontiSports.enabledFlow(context).collectAsState()
    return enabled == true
}

/** The side menu's Sports entry while Sports is on; leaves the page when it is turned off. */
@Composable
fun rememberSportsMenuItem(currentRoute: String?, navController: NavHostController): DrawerItem? {
    // ShontiNuvio: a profile can also hide the tab for itself (ShontiMenuTabs).
    val enabled = rememberSportsEnabled() && com.nuvio.tv.shonti.rememberMenuTabShown(com.nuvio.tv.shonti.ShontiMenuTabs.SPORTS)
    LaunchedEffect(enabled, currentRoute) {
        if (!enabled && currentRoute == Screen.Sports.route) {
            navController.navigate(Screen.Home.route) {
                popUpTo(navController.graph.startDestinationId) { saveState = false }
                launchSingleTop = true
            }
        }
    }
    val label = stringResource(R.string.shonti_sports_title)
    return remember(enabled, label) {
        if (enabled) DrawerItem(route = Screen.Sports.route, label = label, icon = Icons.Default.SportsSoccer) else null
    }
}
