package com.nuvio.tv.shonti.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.nuvio.tv.MainActivity

/**
 * ShontiNuvio launcher mode: takes the remote's Home button (and the TV's own launcher coming up) and brings
 * ShontiNuvio's Home to the front instead. Only the Home key is touched; every other key passes straight through.
 * Does nothing at all while launcher mode is off, or while Android already sends Home to ShontiNuvio natively.
 *
 * Adapted from NuvioTVLauncher's LauncherAccessibilityService (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0).
 */
class ShontiLauncherService : AccessibilityService() {
    private var delivery = HomeFallbackPolicy()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recheckPending = false

    private val recheckHome = Runnable {
        recheckPending = false
        if (HomeForegroundDelivery.isResumed) return@Runnable
        if (!active()) return@Runnable
        if (!delivery.consumeRecheck()) return@Runnable
        launchHome()
        scheduleHomeRecheck()
    }

    /** Launcher mode is on and Android does not already deliver Home to us. */
    private fun active(): Boolean = ShontiLauncher.isEnabled(this) && !ShontiLauncher.isDefaultHome(this)

    private fun scheduleHomeRecheck() {
        mainHandler.removeCallbacks(recheckHome)
        recheckPending = true
        mainHandler.postDelayed(recheckHome, HomeFallbackPolicy.RECHECK_DELAY_MS)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        delivery = HomeFallbackPolicy()
        stockHomeActivities = readStockHomeActivities()
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.flags = AccessibilityServiceInfo.DEFAULT or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            serviceInfo = info
            ShontiLauncher.setOperational(true)
            openAfterBoot()
            // The user was sent to Settings to turn this on: bring them back to ShontiNuvio.
            if (ShontiLauncher.consumeAwaitingSettings(this) && ShontiLauncher.isEnabled(this)) {
                mainHandler.postDelayed({ launchHome() }, 300L)
            }
        } catch (e: Exception) {
            ShontiLauncher.setOperational(false)
            Log.e(TAG, "Error configuring the service", e)
        }
    }

    /** After the TV is switched on, its own launcher comes up first: replace it once, like a real Home app. */
    private fun openAfterBoot() {
        if (SystemClock.elapsedRealtime() > BOOT_WINDOW_MS) return
        if (!active()) return
        mainHandler.postDelayed({ launchHome() }, BOOT_OPEN_DELAY_MS)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return super.onKeyEvent(event)
        if (!active()) return super.onKeyEvent(event)
        // Take the whole press; act on an uncanceled release only.
        if (delivery.acceptKeyRelease(event.eventTime, event.action == KeyEvent.ACTION_UP, event.isCanceled)) {
            launchHome()
            scheduleHomeRecheck()
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val className = event.className?.toString() ?: return
        if (pkg == packageName) {
            delivery.onOtherApplicationWindow()
            return
        }
        if (HomeForegroundDelivery.isResumed) return
        // Runs for every window change in every app: cheap checks first.
        if (!ShontiLauncher.isEnabled(this)) return
        val stockHome = pkg in KNOWN_STOCK_LAUNCHERS || ComponentName(pkg, className) in stockHomeActivities
        if (stockHome) {
            if (ShontiLauncher.isDefaultHome(this)) return
            val now = SystemClock.uptimeMillis()
            if (delivery.acceptLauncherWindow(now)) {
                launchHome()
            } else if (delivery.shouldScheduleRecheck(now) && !recheckPending) {
                scheduleHomeRecheck()
            } else if (!recheckPending && pkg in KNOWN_STOCK_LAUNCHERS && delivery.grantReassert(now)) {
                scheduleHomeRecheck()
            }
        } else if (isApplicationActivity(pkg, className)) {
            delivery.onOtherApplicationWindow()
        }
    }

    /** Every other app's Home activity (the TV's own launcher and any other), read once when the service starts. */
    private var stockHomeActivities: Set<ComponentName> = emptySet()

    private fun readStockHomeActivities(): Set<ComponentName> = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(home, 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            .filter { it.packageName != packageName }
            .toSet()
    }.getOrDefault(emptySet())

    private fun isApplicationActivity(pkg: String, className: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getActivityInfo(ComponentName(pkg, className), 0)
        true
    }.getOrDefault(false)

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cancelRecheck()
        ShontiLauncher.setOperational(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cancelRecheck()
        ShontiLauncher.setOperational(false)
        super.onDestroy()
    }

    private fun cancelRecheck() {
        mainHandler.removeCallbacks(recheckHome)
        recheckPending = false
    }

    private fun launchHome() {
        try {
            if (!HomeForegroundDelivery.deliver()) {
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        putExtra(LauncherHomeRequest.EXTRA_GO_HOME, true)
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                )
            }
            delivery.onLaunch(SystemClock.uptimeMillis())
        } catch (e: Exception) {
            Log.e(TAG, "Could not open Home", e)
        }
    }

    private companion object {
        const val TAG = "ShontiLauncher"
        val KNOWN_STOCK_LAUNCHERS = setOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher"
        )
        const val BOOT_WINDOW_MS = 5 * 60 * 1000L
        const val BOOT_OPEN_DELAY_MS = 200L
    }
}
