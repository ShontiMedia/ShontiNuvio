package com.nuvio.tv.shonti.launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** One app that can be opened from ShontiNuvio's Apps page and Apps row. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    /** Has a TV entry: shown with its banner. */
    val isTvApp: Boolean,
    /** Hidden from the Home row (still on the Apps page, dimmed, so it can be shown again). */
    val hidden: Boolean = false,
)

/**
 * The apps on this TV, like a TV launcher lists them: everything with a TV (leanback) entry, plus apps with only a
 * phone icon. Keeps itself up to date when apps are installed or removed. The order and hidden apps are saved here.
 * Adapted from NuvioTVLauncher's InstalledAppsRepository (GPL-3.0), without icon packs and renaming.
 */
@Singleton
class InstalledAppsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val pm: PackageManager get() = context.packageManager
    private val prefs = context.getSharedPreferences("shonti_launcher_apps", Context.MODE_PRIVATE)
    private val images = LruCache<String, Bitmap>(48)

    private val savedOrder = MutableStateFlow(decodeList(prefs.getString(KEY_ORDER, null)))
    private val savedHidden = MutableStateFlow(decodeList(prefs.getString(KEY_HIDDEN, null)).toSet())

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)

    /**
     * The apps on the TV, looked up once and shared by the Home row and the Apps page (each used to look
     * them up for itself when Home opened). Kept up to date while either is on screen.
     */
    private val installedApps: StateFlow<List<InstalledApp>?> = installed()
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 10_000), null)

    /** Every app, in the user's order (apps not placed yet follow A to Z). */
    val apps: Flow<List<InstalledApp>> = combine(installedApps.filterNotNull(), savedOrder, savedHidden) { list, order, hidden ->
        val rank = order.withIndex().associate { it.value to it.index }
        list.map { it.copy(hidden = it.packageName in hidden) }
            .sortedWith(compareBy<InstalledApp> { rank[it.packageName] ?: Int.MAX_VALUE }.thenBy { it.label.lowercase() })
    }

    /** The apps the Home row shows. */
    val homeApps: Flow<List<InstalledApp>> = apps.map { list -> list.filterNot { it.hidden } }

    fun setHidden(app: InstalledApp, hidden: Boolean) {
        val updated = if (hidden) savedHidden.value + app.packageName else savedHidden.value - app.packageName
        prefs.edit().putString(KEY_HIDDEN, updated.sorted().joinToString("\n")).apply()
        savedHidden.value = updated
    }

    /** Moves [app] one place earlier (-1) or later (+1) in [shown]. */
    fun move(shown: List<InstalledApp>, app: InstalledApp, delta: Int) {
        val order = shown.map { it.packageName }.toMutableList()
        val from = order.indexOf(app.packageName)
        val to = from + delta
        if (from < 0 || to !in order.indices) return
        order.add(to, order.removeAt(from))
        prefs.edit().putString(KEY_ORDER, order.joinToString("\n")).apply()
        savedOrder.value = order
    }

    private fun installed(): Flow<List<InstalledApp>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                images.evictAll()
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(Unit)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }.conflate().map { query() }.flowOn(Dispatchers.IO)

    private fun query(): List<InstalledApp> {
        fun list(category: String) = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        }.getOrDefault(emptyList())
        val tv = list(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val tvPackages = tv.map { it.activityInfo.packageName }.toSet()
        val normal = list(Intent.CATEGORY_LAUNCHER).filter { it.activityInfo.packageName !in tvPackages }
        return (tv.map { it to true } + normal.map { it to false })
            .filter { (ri, _) -> ri.activityInfo.packageName != context.packageName }
            .distinctBy { (ri, _) -> ri.activityInfo.packageName }
            .map { (ri, isTv) ->
                InstalledApp(
                    packageName = ri.activityInfo.packageName,
                    label = ri.loadLabel(pm).toString(),
                    isTvApp = isTv,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    /** The app's banner (TV apps) or icon, loaded off the main thread and remembered. */
    suspend fun image(app: InstalledApp): Bitmap? {
        images.get(app.packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val info = pm.getApplicationInfo(app.packageName, 0)
                val drawable = (if (app.isTvApp) info.loadBanner(pm) else null) ?: info.loadIcon(pm)
                val w = if (app.isTvApp) 320 else 144
                val h = if (app.isTvApp) 180 else 144
                drawable.toBitmap(w, h)
            }.getOrNull()?.also { images.put(app.packageName, it) }
        }
    }

    /** Opens the app. False when it has nothing to open. */
    fun launch(app: InstalledApp): Boolean {
        val intent = pm.getLeanbackLaunchIntentForPackage(app.packageName)
            ?: pm.getLaunchIntentForPackage(app.packageName)
            ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Android's page for the app: Force stop, Uninstall, Clear data. */
    fun openAppInfo(app: InstalledApp): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess

    /** Opens the TV's own settings (Wi-Fi, picture, sound). */
    fun openTvSettings(): Boolean = runCatching {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /** Opens the TV's inputs (HDMI) picker where the TV has one. */
    fun openInputs(): Boolean = runCatching {
        context.startActivity(
            Intent("com.android.tv.action.VIEW_INPUTS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess

    private companion object {
        const val KEY_ORDER = "order"
        const val KEY_HIDDEN = "hidden"

        fun decodeList(saved: String?): List<String> =
            saved?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
    }
}

/** Shared by the Apps page and the Home row. */
@HiltViewModel
class InstalledAppsViewModel @Inject constructor(
    private val repository: InstalledAppsRepository,
) : ViewModel() {
    val apps: StateFlow<List<InstalledApp>> = repository.apps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val homeApps: StateFlow<List<InstalledApp>> = repository.homeApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun image(app: InstalledApp): Bitmap? = repository.image(app)
    fun launch(app: InstalledApp) = repository.launch(app)
    fun openAppInfo(app: InstalledApp) = repository.openAppInfo(app)
    fun setHidden(app: InstalledApp, hidden: Boolean) = repository.setHidden(app, hidden)
    fun move(app: InstalledApp, delta: Int) = repository.move(apps.value, app, delta)
    fun openTvSettings() = repository.openTvSettings()
    fun openInputs() = repository.openInputs()
}
