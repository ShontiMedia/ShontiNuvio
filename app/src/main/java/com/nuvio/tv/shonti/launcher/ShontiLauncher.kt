package com.nuvio.tv.shonti.launcher

import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ShontiNuvio "launcher mode": ShontiNuvio becomes the TV's home screen. Off by default.
 *
 * Two ways the Home button can reach us, both optional and both reversible:
 * - Android's own Home app setting (the [HOME_ALIAS] activity-alias, only enabled while launcher mode is on);
 * - our accessibility service ([ShontiLauncherService]), which takes the Home press on Google TV, where the TV's
 *   own launcher cannot be replaced from the settings. Google TV itself is never disabled.
 *
 * The approach follows NuvioTVLauncher (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0), rewritten for ShontiNuvio.
 */
object ShontiLauncher {
    /** The activity-alias in the manifest that carries the HOME intent filter. */
    const val HOME_ALIAS = "com.nuvio.tv.shonti.launcher.ShontiHome"

    private const val PREFS = "shonti_launcher"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_APPS_ROW = "apps_row"
    private const val KEY_AWAITING_SETTINGS_AT = "awaiting_settings_at"

    private val enabledState = MutableStateFlow<Boolean?>(null)
    private val appsRowState = MutableStateFlow<Boolean?>(null)
    private val serviceOperational = MutableStateFlow(false)

    /** Launcher mode as a flow, for Compose. Reads the saved value on first use. */
    fun enabledFlow(context: Context): StateFlow<Boolean?> {
        if (enabledState.value == null) enabledState.value = isEnabled(context)
        return enabledState.asStateFlow()
    }

    /** True while our accessibility service is bound and configured (not proof the firmware sends it Home). */
    val operational: StateFlow<Boolean> = serviceOperational.asStateFlow()

    internal fun setOperational(value: Boolean) {
        serviceOperational.value = value
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    /** Turns launcher mode on or off. Off also stops offering ShontiNuvio as a Home app. */
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        enabledState.value = enabled
        setHomeAliasEnabled(context, enabled)
    }

    /** Whether the Apps row is shown on Home in launcher mode. On by default. */
    fun appsRowEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_APPS_ROW, true)

    fun setAppsRowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_APPS_ROW, enabled).apply()
        appsRowState.value = enabled
    }

    fun appsRowFlow(context: Context): StateFlow<Boolean?> {
        if (appsRowState.value == null) appsRowState.value = appsRowEnabled(context)
        return appsRowState.asStateFlow()
    }

    private fun setHomeAliasEnabled(context: Context, enabled: Boolean) {
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context.packageName, HOME_ALIAS),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    /** Android sends the Home button straight to ShontiNuvio (it is the TV's Home app). */
    fun isDefaultHome(context: Context): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }.getOrDefault(false)

    fun isServiceEnabled(context: Context): Boolean = runCatching {
        Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1 &&
            enabledServices(context).contains(ComponentName(context, ShontiLauncherService::class.java))
    }.getOrDefault(false)

    private fun enabledServices(context: Context): List<ComponentName> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')
            ?.mapNotNull { ComponentName.unflattenFromString(it) }
            .orEmpty()

    /** The Home button brings ShontiNuvio up right now (natively or through our service). */
    fun homeWorks(context: Context): Boolean =
        isEnabled(context) && (isDefaultHome(context) || (isServiceEnabled(context) && serviceOperational.value))

    /**
     * Other launchers that also take the Home button through accessibility (Monet, Projectivy, NuvioTVLauncher...).
     * Two of them fight over every press, so the setup asks the user to turn the others off. Returns app names.
     */
    fun competingLaunchers(context: Context): List<String> {
        val pm = context.packageManager
        val homePackages = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
        return enabledServices(context)
            .map { it.packageName }
            .distinct()
            .filter { it != context.packageName && it in homePackages }
            .map { pkg ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            }
    }

    /** The ShontiNuvio installer apps (store and test), see installer/ in this repo. */
    private val INSTALLER_PACKAGES = listOf("com.shontinuvio.installer", "com.shontinuvio.installer.test")

    /**
     * Android 13+ "restricted setting": ShontiNuvio was once installed from a file (Downloader, a browser, a USB
     * stick), so the TV refuses to turn on its accessibility service. Android keeps this mark through every update,
     * also an update made by the ShontiNuvio installer; only removing the app and installing it again through the
     * installer clears it.
     */
    fun isRestrictedByInstallSource(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return runCatching {
            val ops = context.getSystemService(AppOpsManager::class.java) ?: return@runCatching false
            ops.unsafeCheckOpNoThrow(
                "android:access_restricted_settings",
                context.applicationInfo.uid,
                context.packageName
            ) == AppOpsManager.MODE_ERRORED
        }.getOrDefault(false)
    }

    /** The installed ShontiNuvio installer, or null. */
    fun installerPackage(context: Context): String? = INSTALLER_PACKAGES.firstOrNull { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    /** Opens the ShontiNuvio installer. False when it is not on the TV. */
    fun openInstaller(context: Context): Boolean {
        val pkg = installerPackage(context) ?: return false
        val pm = context.packageManager
        val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** The service opens ShontiNuvio's Home as soon as it starts, if that is in the next ten minutes. */
    internal fun expectReturnFromSettings(context: Context) {
        prefs(context).edit().putLong(KEY_AWAITING_SETTINGS_AT, System.currentTimeMillis()).apply()
    }

    /** Opens Android's accessibility page (this service's own page on Android 14+). */
    fun openAccessibilitySettings(context: Context) {
        expectReturnFromSettings(context)
        val service = ComponentName(context, ShontiLauncherService::class.java)
        val opened = Build.VERSION.SDK_INT >= 34 && runCatching {
            context.startActivity(
                Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, service.flattenToString())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }.isSuccess
        if (!opened) runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
    }

    /** True once if the user was sent to Settings in the last ten minutes (to bring them back afterwards). */
    internal fun consumeAwaitingSettings(context: Context): Boolean {
        val p = prefs(context)
        val at = p.getLong(KEY_AWAITING_SETTINGS_AT, 0L)
        if (at == 0L) return false
        p.edit().remove(KEY_AWAITING_SETTINGS_AT).apply()
        return System.currentTimeMillis() - at < 10 * 60 * 1000L
    }

    /** Android's "choose Home app" request, where the TV offers one (most Google TVs don't). Null when not offered. */
    fun createHomeRoleRequest(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val roles = context.getSystemService(RoleManager::class.java) ?: return@runCatching null
            if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) null
            else roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }.getOrNull()
    }

    /** Opens Android's Home app chooser page, where the TV has one. */
    fun openHomeSettings(context: Context): Boolean = runCatching {
        context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /**
     * Android removes an app's accessibility service from the enabled list whenever the app is force-stopped
     * (Settings > Force stop, `am force-stop`, `am start -S`), so launcher mode silently stops taking the Home
     * button. When launcher mode is on and the app holds WRITE_SECURE_SETTINGS (granted once by adb), switch our
     * service back on, keeping every other enabled service. Returns true when it was re-enabled.
     */
    fun repairService(context: Context): Boolean = runCatching {
        if (!isEnabled(context) || isDefaultHome(context) || isServiceEnabled(context)) return@runCatching false
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
            return@runCatching false
        }
        val ours = ComponentName(context, ShontiLauncherService::class.java)
        val services = (enabledServices(context) + ours).distinct().joinToString(":") { it.flattenToString() }
        val resolver = context.contentResolver
        Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services)
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        android.util.Log.i("ShontiLauncher", "Home button service was off (app force-stopped?); switched it back on")
        true
    }.getOrDefault(false)

    /** The adb command that turns the Home button service on (for a helper with a computer). */
    fun adbEnableCommand(context: Context): String {
        val service = ComponentName(context, ShontiLauncherService::class.java).flattenToShortString()
        // The grant lets ShontiNuvio switch the service back on by itself after a force-stop (see repairService).
        return "adb shell settings put secure enabled_accessibility_services $service && " +
            "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
    }
}
