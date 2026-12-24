package com.nuvio.tv.shonti.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.R
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.navigation.Screen
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * ShontiNuvio launcher mode: the few things MainActivity needs, kept here so MainActivity only gets one-line hooks.
 */
object LauncherHooks {
    /** One event per Home press while ShontiNuvio is the home screen. */
    private val homeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val appsRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** MainActivity.onResume: Home pressed while we are already in front comes straight here. */
    fun onResume(activity: Activity) {
        ShontiLauncher.repairService(activity)
        HomeForegroundDelivery.attach(activity) { homeRequests.tryEmit(Unit) }
    }

    /** MainActivity.onPause. */
    fun onPause(activity: Activity) {
        HomeForegroundDelivery.detach(activity)
    }

    /** MainActivity.onCreate / onNewIntent: a Home press (or the Apps button) that started or reached the activity. */
    fun onIntent(intent: Intent?) {
        if (LauncherHomeRequest.isAppsRequest(intent)) appsRequests.tryEmit(Unit)
        else if (LauncherHomeRequest.isHomeRequest(intent)) homeRequests.tryEmit(Unit)
    }

    /** Back on the top screen with the menu open would close the app: not when ShontiNuvio is the home screen. */
    fun suppressAppExit(activity: Activity): Boolean = ShontiLauncher.isEnabled(activity)

    /**
     * Inside the main navigation: Home goes to the top of Home (from anywhere, the player included); the remote's
     * Apps button opens the Apps page. [goHome] is MainActivity's own "go to Home, or scroll it to the top".
     */
    @Composable
    fun NavigationEffects(navController: NavHostController, goHome: () -> Unit) {
        LaunchedEffect(navController) {
            homeRequests.collect {
                // Only once the main screens are there (not over first-run setup or profile selection).
                val hasHome = runCatching { navController.getBackStackEntry(Screen.Home.route) }.isSuccess
                // Pages above Home (a title, its sources, the player) are closed first. The menu's own way to Home
                // saves them and then restores them at once, so from there the button seemed to do nothing.
                if (hasHome) runCatching {
                    navController.popBackStack(Screen.Home.route, inclusive = false)
                    goHome()
                }
            }
        }
        LaunchedEffect(navController) {
            appsRequests.collect {
                val hasHome = runCatching { navController.getBackStackEntry(Screen.Home.route) }.isSuccess
                if (hasHome) runCatching {
                    navController.navigate(APPS_ROUTE) { launchSingleTop = true }
                }
            }
        }
    }

    /** The side menu's "Apps" entry, shown in launcher mode only. */
    @Composable
    fun rememberAppsMenuItem(): DrawerItem? {
        val context = LocalContext.current
        val enabled by ShontiLauncher.enabledFlow(context).collectAsState()
        val label = stringResource(R.string.shonti_launcher_apps_title)
        return remember(enabled, label) {
            if (enabled == true) DrawerItem(route = APPS_ROUTE, label = label, icon = Icons.Filled.Apps) else null
        }
    }

    private const val PINNED_PREFIX = "app:"

    /** The apps pinned to the menu (Apps page, hold OK on an app), in launcher mode only. */
    @Composable
    fun rememberPinnedAppItems(): List<DrawerItem> {
        val context = LocalContext.current
        val enabled by ShontiLauncher.enabledFlow(context).collectAsState()
        if (enabled != true) return emptyList()
        val repository = remember { repository(context) }
        val pinned by repository.pinned.collectAsState()
        val items by produceState(emptyList<DrawerItem>(), pinned) {
            value = pinned.mapNotNull { pkg ->
                repository.menuIcon(pkg)?.let { (label, icon) ->
                    DrawerItem(route = PINNED_PREFIX + pkg, label = label, image = icon.asImageBitmap())
                }
            }
        }
        return items
    }

    /** A press on a menu item: true when it was a pinned app, which is opened here (it is no page of ours). */
    fun openPinnedApp(context: Context, route: String): Boolean {
        if (!route.startsWith(PINNED_PREFIX)) return false
        if (!repository(context).launch(route.removePrefix(PINNED_PREFIX))) {
            Toast.makeText(context, heEn("האפליקציה לא נפתחה", "The app didn't open"), Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun repository(context: Context) =
        EntryPointAccessors.fromApplication(context.applicationContext, PinnedAppsEntryPoint::class.java).installedApps()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface PinnedAppsEntryPoint {
    fun installedApps(): InstalledAppsRepository
}
