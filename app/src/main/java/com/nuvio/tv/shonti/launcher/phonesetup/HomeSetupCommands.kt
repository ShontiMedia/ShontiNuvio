package com.nuvio.tv.shonti.launcher.phonesetup

/**
 * The shell commands of the phone setup, without Android classes so they can be tested. They do what the adb
 * command for a computer does (see ShontiLauncher.adbEnableCommand), and keep every other accessibility service.
 *
 * The phone setup follows NuvioTVLauncher's (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0), rewritten for ShontiNuvio.
 */
internal object HomeSetupCommands {
    const val READ_SERVICES = "settings get secure enabled_accessibility_services"
    const val ACCESSIBILITY_ON = "settings put secure accessibility_enabled 1"

    /** Lets ShontiNuvio switch its own service back on later (ShontiLauncher.repairService). */
    fun grantSecureSettings(pkg: String) = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS"

    /** Android 13+: lifts the block on apps installed from a file. Unknown on older versions, which ignore it. */
    fun liftRestriction(pkg: String) = "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow"

    fun writeServices(list: String) = "settings put secure enabled_accessibility_services '$list'"

    /** The list without [pkg]/[cls], or null when nothing is left. */
    fun withoutService(current: String?, pkg: String, cls: String): String? =
        withService(current, pkg, cls).removeSuffix("$pkg/$cls").trimEnd(':').ifEmpty { null }

    const val CLEAR_SERVICES = "settings delete secure enabled_accessibility_services"

    /** Android's colon separated list with [pkg]/[cls] added. Both ways Android writes a name count as already there. */
    fun withService(current: String?, pkg: String, cls: String): String {
        val full = "$pkg/$cls"
        val short = if (cls.startsWith("$pkg.")) "$pkg/${cls.removePrefix(pkg)}" else full
        val parts = current?.trim().orEmpty().takeUnless { it == "null" }.orEmpty().split(':').filter { SERVICE.matches(it) }
        return (parts.filter { it != full && it != short } + full).joinToString(":")
    }

    /** package/class: anything else (an error text instead of the list) never goes back into a command. */
    private val SERVICE = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")

    private val CODE = Regex("\\d{6}")
    fun isPairingCode(value: String): Boolean = CODE.matches(value)
}
