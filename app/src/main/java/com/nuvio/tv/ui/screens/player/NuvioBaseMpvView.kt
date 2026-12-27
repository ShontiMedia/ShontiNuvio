package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.util.AttributeSet
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import `is`.xyz.mpv.MPV
import java.io.File
import kotlin.concurrent.thread

abstract class NuvioBaseMpvView(context: Context, attrs: AttributeSet?) : SurfaceView(context, attrs),
    SurfaceHolder.Callback {

    private var mpvInstance: MPV? = null

    val mpv: MPV
        get() = mpvInstance ?: createMpv().also { mpvInstance = it }

    protected open fun createMpv(): MPV = MPV(context)

    private var filePath: String? = null

    private var voInUse: String = "gpu"

    fun initialize(configDir: String, cacheDir: String) {
        mpv.setConfigDir(configDir)
        mpv.setCacheDir(cacheDir)
        initOptions()
        // MPV 0.2 initializes in its constructor. Keep existing config files and
        // their precedence over normal options, before the hardcoded options.
        restoreLegacyMpvConfiguration(configDir) { command, path -> mpv.command(command, path) }
        postInitOptions()
        mpv.setOptionString("force-window", "no")
        mpv.setOptionString("idle", "once")
        holder.addCallback(this)
        observeProperties()
    }

    fun destroy() {
        holder.removeCallback(this)
        val instance = mpvInstance ?: return
        mpvInstance = null
        if (!closeOffThread("mpv-close", CLOSE_WAIT_MS) { instance.close() }) {
            Log.w(TAG, "libmpv is still closing after ${CLOSE_WAIT_MS}ms, finishing in the background")
            renewSurface()
        }
    }

    /** The player that is still closing holds the current surface, and the next one can't draw on it. */
    private fun renewSurface() {
        if (!isAttachedToWindow || visibility != VISIBLE) return
        visibility = INVISIBLE
        postOnAnimation { visibility = VISIBLE }
    }

    protected abstract fun initOptions()
    protected abstract fun postInitOptions()
    protected abstract fun observeProperties()

    fun playFile(filePath: String) {
        this.filePath = filePath
    }

    fun setVo(vo: String) {
        voInUse = vo
        mpv.setOptionString("vo", vo)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        Log.w(TAG, "attaching surface")
        mpv.attachSurface(holder.surface)
        mpv.setOptionString("force-window", "yes")

        val pendingFile = filePath
        if (pendingFile != null) {
            mpv.command("loadfile", pendingFile)
            filePath = null
        } else {
            mpv.setPropertyString("vo", voInUse)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Log.w(TAG, "detaching surface")
        mpv.setPropertyString("vo", "null")
        mpv.setPropertyString("force-window", "no")
        mpv.detachSurface()
    }

    companion object {
        private const val TAG = "mpv"
        private const val CLOSE_WAIT_MS = 1_000L
    }
}

/**
 * ShontiNuvio: libmpv's close waits for its network threads. On a stuck channel that takes many seconds, and on the
 * main thread the app stopped responding. The usual quick close is still waited for, so the video decoder is free
 * before the next player starts.
 *
 * @return false when [close] is still running after [waitMs]; it then finishes on its own thread
 */
internal fun closeOffThread(name: String, waitMs: Long, close: () -> Unit): Boolean {
    val closing = thread(name = name, isDaemon = true) {
        runCatching(close).onFailure { Log.w("mpv", "Failed to close libmpv cleanly: ${it.message}") }
    }
    closing.join(waitMs)
    return !closing.isAlive
}

internal fun restoreLegacyMpvConfiguration(configDir: String, command: (String, String) -> Unit) {
    File(configDir, "mpv.conf").takeIf { it.isFile }?.let { command("load-config-file", it.path) }
    File(configDir, "input.conf").takeIf { it.isFile }?.let { command("load-input-conf", it.path) }
}
