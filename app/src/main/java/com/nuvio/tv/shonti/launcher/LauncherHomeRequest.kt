package com.nuvio.tv.shonti.launcher

import android.content.Intent

/**
 * "Go to the top of Home" requests reaching MainActivity in launcher mode: from [ShontiLauncherService]
 * (the Home press it took, as [EXTRA_GO_HOME]) or from Android itself when ShontiNuvio is the Home app.
 */
object LauncherHomeRequest {
    const val EXTRA_GO_HOME = "com.nuvio.tv.shonti.extra.GO_HOME"
    const val EXTRA_OPEN_APPS = "com.nuvio.tv.shonti.extra.OPEN_APPS"

    fun isHomeRequest(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.getBooleanExtra(EXTRA_GO_HOME, false)) return true
        return intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
    }

    fun isAppsRequest(intent: Intent?): Boolean =
        intent != null && (intent.getBooleanExtra(EXTRA_OPEN_APPS, false) || intent.action == Intent.ACTION_ALL_APPS)
}

/** Main thread only. Lets the service hand a Home press to MainActivity while it is already in front. */
internal object HomeForegroundDelivery {
    private var owner: Any? = null
    private var receiver: (() -> Unit)? = null

    val isResumed: Boolean get() = receiver != null

    fun attach(owner: Any, receiver: () -> Unit) {
        this.owner = owner
        this.receiver = receiver
    }

    fun detach(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        receiver = null
    }

    fun deliver(): Boolean {
        val target = receiver ?: return false
        target()
        return true
    }
}

/**
 * When to bring ShontiNuvio up over the TV's own launcher, with bounded re-checks so two launchers can never
 * end up in a loop. Adapted from NuvioTVLauncher's HomeFallbackPolicy (GPL-3.0).
 */
internal class HomeFallbackPolicy {
    private var lastKeyRelease: Long? = null
    private var lastLaunchAt: Long? = null
    private var launcherWindowHandled = false
    private var rechecksLeft = 0
    private var reassertsLeft = MAX_REASSERTS
    private var reassertWindowStart = 0L

    fun acceptKeyRelease(pressedAtMs: Long, isRelease: Boolean, isCanceled: Boolean): Boolean {
        if (!isRelease || isCanceled) return false
        val previous = lastKeyRelease
        if (previous != null && pressedAtMs - previous < MIN_PRESS_GAP_MS) return false
        lastKeyRelease = pressedAtMs
        rechecksLeft = MAX_RECHECKS
        return true
    }

    fun shouldScheduleRecheck(nowMs: Long): Boolean {
        if (rechecksLeft <= 0) return false
        val previous = lastLaunchAt ?: return false
        return nowMs - previous in 0..RECENT_LAUNCH_MS
    }

    fun consumeRecheck(): Boolean {
        if (rechecksLeft <= 0) return false
        rechecksLeft--
        return true
    }

    fun onOtherApplicationWindow() {
        launcherWindowHandled = false
    }

    fun grantReassert(nowMs: Long): Boolean {
        if (nowMs - reassertWindowStart > REASSERT_WINDOW_MS) {
            reassertWindowStart = nowMs
            reassertsLeft = MAX_REASSERTS
        }
        if (reassertsLeft <= 0) return false
        reassertsLeft--
        if (rechecksLeft < 1) rechecksLeft = 1
        return true
    }

    fun acceptLauncherWindow(nowMs: Long): Boolean {
        if (launcherWindowHandled) return false
        launcherWindowHandled = true
        val previous = lastLaunchAt
        return previous == null || nowMs - previous > WINDOW_DEBOUNCE_MS
    }

    fun onLaunch(nowMs: Long) {
        lastLaunchAt = nowMs
    }

    companion object {
        const val MIN_PRESS_GAP_MS = 120L
        const val WINDOW_DEBOUNCE_MS = 400L
        const val RECENT_LAUNCH_MS = 1_000L
        const val RECHECK_DELAY_MS = 600L
        const val MAX_RECHECKS = 2
        const val MAX_REASSERTS = 2
        const val REASSERT_WINDOW_MS = 20_000L
    }
}
