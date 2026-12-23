package com.nuvio.tv.ui.components

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

internal object LaunchAnimationGpu {

    private const val TAG = "LaunchAnimationGpu"
    private const val PREFERENCES = "launch_animation"

    // Both hold the install stamp of the app build they were written by, so every update tries the surface again.
    // (The older boolean keys "surface_started" / "surface_disabled" switched it off for good and are ignored.)
    // Shonti + official: an unfinished splash only switches the surface off when the process died of a native crash.
    private const val KEY_SURFACE_STARTED = "surface_started_build"
    private const val KEY_SURFACE_DISABLED = "surface_disabled_build"
    private const val NO_BUILD = -1L
    private const val SIGKILL = 9
    private const val FINISH_DELAY_MS = 1_500L
    private val UtgardRenderer = Regex("""Mali-[234]\d0""", RegexOption.IGNORE_CASE)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingFinish: Runnable? = null

    @Volatile
    private var surfaceSupported: Boolean? = null

    fun surfaceSupported(context: Context): Boolean = surfaceSupported ?: run {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val build = installStamp(context)
        if (preferences.getLong(KEY_SURFACE_STARTED, NO_BUILD) == build) {
            val editor = preferences.edit().remove(KEY_SURFACE_STARTED)
            if (lastExitWasNativeCrash(context)) editor.putLong(KEY_SURFACE_DISABLED, build)
            editor.apply()
        }
        val supported = if (preferences.getLong(KEY_SURFACE_DISABLED, NO_BUILD) == build) {
            Log.i(TAG, "surface=false after a crash during the surface splash")
            false
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            Log.i(TAG, "sdk=${Build.VERSION.SDK_INT} surface=false")
            false
        } else {
            val renderer = renderer()
            (renderer != null && !UtgardRenderer.containsMatchIn(renderer)).also {
                Log.i(TAG, "renderer=$renderer surface=$it")
            }
        }
        surfaceSupported = supported
        supported
    }

    fun markSurfaceStarted(context: Context) {
        pendingFinish?.let(mainHandler::removeCallbacks)
        pendingFinish = null
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putLong(KEY_SURFACE_STARTED, installStamp(context)).apply()
    }

    fun markSurfaceFinished(context: Context) {
        val finish = Runnable {
            pendingFinish = null
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().remove(KEY_SURFACE_STARTED).apply()
        }
        pendingFinish = finish
        mainHandler.postDelayed(finish, FINISH_DELAY_MS)
    }

    /** Changes with every install or update of the app. */
    private fun installStamp(context: Context): Long =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)

    private fun lastExitWasNativeCrash(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val manager = context.getSystemService(ActivityManager::class.java) ?: return true
        val exit = runCatching { manager.getHistoricalProcessExitReasons(null, 0, 1) }.getOrNull()?.firstOrNull() ?: return true
        Log.i(TAG, "unfinished surface splash, exit reason=${exit.reason} status=${exit.status}")
        return isNativeCrash(exit.reason, exit.status)
    }

    internal fun isNativeCrash(reason: Int, status: Int): Boolean =
        reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            (reason == ApplicationExitInfo.REASON_SIGNALED && status != SIGKILL)

    private fun renderer(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return null
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        return try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val configAttributes = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            if (!EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, count, 0) || count[0] == 0) {
                return null
            }
            val config = configs[0] ?: return null
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            if (context == EGL14.EGL_NO_CONTEXT) return null
            surface = EGL14.eglCreatePbufferSurface(
                display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            if (surface == EGL14.EGL_NO_SURFACE) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            GLES20.glGetString(GLES20.GL_RENDERER)
        } catch (e: Exception) {
            Log.w(TAG, "GPU query failed", e)
            null
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
