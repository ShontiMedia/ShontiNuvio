package com.nuvio.app.shonti.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal actual object ShontiLauncher {
    /** The activity (androidApp manifest) with the HOME intent filter. Disabled until the switch is on. */
    private const val HOME_ACTIVITY = "com.nuvio.app.launcher.ShontiHome"

    /** On a Home intent that only opens ShontiNuvio (a link, a notification): not a Home press. */
    private const val EXTRA_KEEP_SCREEN = "shonti_keep_screen"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_PINNED = "pinned"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_ASKED = "asked"
    private const val REQUEST_HOME_ROLE = 7341
    private const val TABLET_MIN_WIDTH_DP = 600
    private const val ICON_PX = 168

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val icons = LruCache<String, ImageBitmap>(120)

    private var context: Context? = null
    private var front: WeakReference<Activity>? = null
    private val openActivities = mutableListOf<WeakReference<Activity>>()
    private var receiver: BroadcastReceiver? = null
    private var installed: List<LauncherApp> = emptyList()

    private val enabledState = MutableStateFlow(false)
    private val defaultHomeState = MutableStateFlow(false)
    private val appsState = MutableStateFlow<List<LauncherApp>>(emptyList())
    private val homePressEvents =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    actual val enabled: StateFlow<Boolean> = enabledState.asStateFlow()
    actual val isDefaultHome: StateFlow<Boolean> = defaultHomeState.asStateFlow()
    actual val apps: StateFlow<List<LauncherApp>> = appsState.asStateFlow()
    actual val homePresses: Flow<Unit> = homePressEvents.asSharedFlow()

    actual val isSupported: Boolean
        get() {
            val context = context ?: return false
            return context.resources.configuration.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP &&
                !context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        }

    private fun prefs(context: Context) = context.getSharedPreferences("shonti_launcher", Context.MODE_PRIVATE)

    fun initialize(context: Context) {
        if (this.context != null) return
        val app = context.applicationContext
        this.context = app
        enabledState.value = prefs(app).getBoolean(KEY_ENABLED, false)
        refreshDefaultHome()
        if (enabledState.value) startWatchingApps(app)
    }

    // region Activities

    /** Started by Android as the Home screen (or through [openInHome]). */
    private fun isHomeIntent(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)

    /**
     * MainActivity.onCreate, before anything is loaded. True: ShontiNuvio is already open as the Home screen, so
     * this second copy (app icon, link, notification) hands over to it and must finish.
     */
    fun handOverToHome(activity: Activity, linkExtra: String): Boolean {
        val app = activity.applicationContext
        if (isHomeIntent(activity.intent) || !prefs(app).getBoolean(KEY_ENABLED, false)) return false
        val homeIsOpen = openActivities.any { it.get()?.let { open -> isHome(open) && !open.isFinishing } == true }
        if (!homeIsOpen || !resolvesToUs(app)) return false
        val link = activity.intent?.dataString ?: activity.intent?.getStringExtra(linkExtra)
        // No component: Android only treats a package-level Home intent as the Home screen itself.
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(app.packageName)
            .putExtra(EXTRA_KEEP_SCREEN, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (link != null) home.putExtra(linkExtra, link)
        return runCatching { activity.startActivity(home) }.isSuccess
    }

    private fun isHome(activity: Activity): Boolean = activity.javaClass.name == HOME_ACTIVITY

    fun onActivityCreated(activity: Activity) {
        openActivities.removeAll { it.get() == null }
        // One copy at a time: the Home screen replaces a copy opened earlier from the app icon.
        if (isHome(activity)) {
            openActivities.mapNotNull { it.get() }
                .filter { !isHome(it) && !it.isFinishing }
                .forEach { it.finishAndRemoveTask() }
        }
        openActivities.add(WeakReference(activity))
    }

    fun onActivityDestroyed(activity: Activity) {
        openActivities.removeAll { it.get() == null || it.get() === activity }
    }

    fun onActivityResumed(activity: Activity) {
        front = WeakReference(activity)
        refreshDefaultHome()
    }

    fun onActivityPaused(activity: Activity) {
        if (front?.get() === activity) front = null
    }

    /** MainActivity.onNewIntent. */
    fun onNewIntent(intent: Intent) {
        if (isHomeIntent(intent) && !intent.getBooleanExtra(EXTRA_KEEP_SCREEN, false)) homePressEvents.tryEmit(Unit)
    }

    // endregion

    // region The Home app

    actual fun setEnabled(on: Boolean) {
        val context = context ?: return
        if (on == enabledState.value) return
        prefs(context).edit().putBoolean(KEY_ENABLED, on).commit()
        enabledState.value = on
        if (on) startWatchingApps(context) else stopWatchingApps(context)
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context.packageName, HOME_ACTIVITY),
                if (on) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                PackageManager.DONT_KILL_APP,
            )
        }
        scope.launch {
            delay(600) // Android needs a moment to see that ShontiNuvio can (or can no longer) be the Home app.
            refreshDefaultHome()
            if (on && enabledState.value && !defaultHomeState.value) chooseHomeApp()
        }
    }

    actual fun chooseHomeApp() {
        val activity = front?.get() ?: return
        val prefs = prefs(activity.applicationContext)
        // Android stops showing its question after it was turned down, so it is asked once; then its settings page.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !prefs.getBoolean(KEY_ASKED, false)) {
            val roles = activity.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                prefs.edit().putBoolean(KEY_ASKED, true).apply()
                val asked = runCatching {
                    @Suppress("DEPRECATION")
                    activity.startActivityForResult(
                        roles.createRequestRoleIntent(RoleManager.ROLE_HOME),
                        REQUEST_HOME_ROLE,
                    )
                }.isSuccess
                if (asked) return
            }
        }
        val opened = runCatching { activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }.isSuccess
        if (!opened) openDeviceSettings()
    }

    private fun refreshDefaultHome() {
        val context = context ?: return
        defaultHomeState.value = enabledState.value && resolvesToUs(context)
    }

    private fun resolvesToUs(context: Context): Boolean = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }.getOrDefault(false)

    // endregion

    // region Apps

    private fun startWatchingApps(context: Context) {
        if (receiver == null) {
            val changes = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    intent?.data?.schemeSpecificPart?.let(icons::remove)
                    loadApps(context)
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(context, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = changes
        }
        loadApps(context)
    }

    private fun stopWatchingApps(context: Context) {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        installed = emptyList()
        appsState.value = emptyList()
    }

    private fun loadApps(context: Context) {
        scope.launch {
            val found = withContext(Dispatchers.IO) { queryApps(context) }
            if (!enabledState.value) return@launch
            installed = found
            arrange(context)
        }
    }

    private fun queryApps(context: Context): List<LauncherApp> = runCatching {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { LauncherApp(packageName = it.activityInfo.packageName, label = it.loadLabel(pm).toString()) }
    }.getOrDefault(emptyList())

    private fun arrange(context: Context) {
        appsState.value = arrangeLauncherApps(
            installed = installed,
            pinned = decodePackageList(prefs(context).getString(KEY_PINNED, null)),
            hidden = decodePackageList(prefs(context).getString(KEY_HIDDEN, null)).toSet(),
        )
    }

    private fun updateList(key: String, packageName: String, include: Boolean) {
        val context = context ?: return
        val others = decodePackageList(prefs(context).getString(key, null)) - packageName
        val updated = if (include) others + packageName else others
        prefs(context).edit().putString(key, updated.joinToString("\n")).apply()
    }

    actual fun setPinned(app: LauncherApp, pinned: Boolean) {
        updateList(KEY_PINNED, app.packageName, pinned)
        if (pinned) updateList(KEY_HIDDEN, app.packageName, false)
        context?.let(::arrange)
    }

    actual fun setHidden(app: LauncherApp, hidden: Boolean) {
        updateList(KEY_HIDDEN, app.packageName, hidden)
        if (hidden) updateList(KEY_PINNED, app.packageName, false)
        context?.let(::arrange)
    }

    actual fun open(app: LauncherApp): Boolean {
        val context = context ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
        return start(intent)
    }

    actual fun openAppInfo(app: LauncherApp) {
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
    }

    actual fun openDeviceSettings() {
        start(Intent(Settings.ACTION_SETTINGS))
    }

    private fun start(intent: Intent): Boolean {
        val from = front?.get() ?: context ?: return false
        return runCatching { from.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    actual suspend fun icon(app: LauncherApp): ImageBitmap? {
        icons.get(app.packageName)?.let { return it }
        val context = context ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(app.packageName).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
            }.getOrNull()
        }?.also { icons.put(app.packageName, it) }
    }

    // endregion
}
