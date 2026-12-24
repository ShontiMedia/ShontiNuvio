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
import kotlinx.coroutines.flow.asStateFlow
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
    /** Has its own icon in the app's menu. */
    val pinned: Boolean = false,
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

    private val savedPinned = MutableStateFlow(decodeList(prefs.getString(KEY_PINNED, null)))

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)

    /**
     * The apps on the TV, looked up once and shared by the Home row and the Apps page (each used to look
     * them up for itself when Home opened). Kept up to date while either is on screen.
     */
    private val installedApps: StateFlow<List<InstalledApp>?> = installed()
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 10_000), null)

    /** Every app, in the user's order (apps not placed yet follow A to Z). */
    val apps: Flow<List<InstalledApp>> = combine(installedApps.filterNotNull(), savedOrder, savedHidden, savedPinned) { list, order, hidden, pinned ->
        val rank = order.withIndex().associate { it.value to it.index }
        list.map { it.copy(hidden = it.packageName in hidden, pinned = it.packageName in pinned) }
            .sortedWith(compareBy<InstalledApp> { rank[it.packageName] ?: Int.MAX_VALUE }.thenBy { it.label.lowercase() })
    }

    /** The apps the Home row shows. */
    val homeApps: Flow<List<InstalledApp>> = apps.map { list -> list.filterNot { it.hidden } }

    fun setHidden(app: InstalledApp, hidden: Boolean) {
        val updated = if (hidden) savedHidden.value + app.packageName else savedHidden.value - app.packageName
        prefs.edit().putString(KEY_HIDDEN, updated.sorted().joinToString("\n")).apply()
        savedHidden.value = updated
    }

    /** The apps pinned to the menu, in the order they were pinned (package names, some may be gone by now). */
    val pinned: StateFlow<List<String>> = savedPinned.asStateFlow()

    /** False when [MAX_PINNED] apps are pinned already. */
    fun setPinned(app: InstalledApp, pinned: Boolean): Boolean {
        val before = savedPinned.value - app.packageName
        // Apps removed from the TV don't take a place.
        val present = before.filter { pkg -> runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess }
        if (pinned && present.size >= MAX_PINNED) return false
        val updated = if (pinned) present + app.packageName else present
        prefs.edit().putString(KEY_PINNED, updated.joinToString("\n")).apply()
        savedPinned.value = updated
        return true
    }

    /** A pinned app's name and square icon for the menu; null when it isn't on the TV any more. */
    suspend fun menuIcon(packageName: String): Pair<String, Bitmap>? = withContext(Dispatchers.IO) {
        runCatching {
            val info = pm.getApplicationInfo(packageName, 0)
            info.loadLabel(pm).toString() to info.loadIcon(pm).toBitmap(96, 96)
        }.getOrNull()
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
    fun launch(app: InstalledApp): Boolean = launch(app.packageName)

    fun launch(packageName: String): Boolean {
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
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

    companion object {
        /** More would push the menu's own tabs off the screen. */
        const val MAX_PINNED = 3
        private const val KEY_PINNED = "pinned"
        private const val KEY_ORDER = "order"
        private const val KEY_HIDDEN = "hidden"

        private fun decodeList(saved: String?): List<String> =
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
    fun setPinned(app: InstalledApp, pinned: Boolean): Boolean = repository.setPinned(app, pinned)
    fun move(app: InstalledApp, delta: Int) = repository.move(apps.value, app, delta)
    fun openTvSettings() = repository.openTvSettings()
    fun openInputs() = repository.openInputs()
}
