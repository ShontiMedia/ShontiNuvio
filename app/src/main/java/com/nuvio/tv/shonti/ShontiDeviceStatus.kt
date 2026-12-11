package com.nuvio.tv.shonti

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.net.TrafficStats
import android.os.Debug
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import coil3.SingletonImageLoader

/**
 * ShontiNuvio: "Device status" in the Shonti settings. What Android lets an ordinary app read: the TV's memory, our
 * own memory and CPU, free storage and how fast ShontiNuvio is downloading. Other apps' CPU is not readable.
 */
object ShontiDeviceStatus {
    data class Snapshot(
        val totalRamBytes: Long,
        val availRamBytes: Long,
        val lowMemory: Boolean,
        val appRamBytes: Long,
        /** Share of the whole CPU (all cores) used by ShontiNuvio since the previous sample, 0..100; null on the first. */
        val appCpuPercent: Double?,
        val cores: Int,
        val freeStorageBytes: Long,
        val totalStorageBytes: Long,
        /** Bytes per second ShontiNuvio received since the previous sample; null on the first. */
        val downloadBytesPerSec: Long?,
    )

    /** Keeps the previous sample so CPU and download speed are rates. One per open panel. */
    class Sampler(private val context: Context) {
        private var lastWallMs = 0L
        private var lastCpuMs = 0L
        private var lastRxBytes = -1L

        fun sample(): Snapshot {
            val app = context.applicationContext
            val am = app.getSystemService(ActivityManager::class.java)
            val mem = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mem)
            val pss = runCatching {
                val info = Debug.MemoryInfo()
                Debug.getMemoryInfo(info)
                info.totalPss.toLong() * 1024L
            }.getOrDefault(0L)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val now = SystemClock.elapsedRealtime()
            val cpu = Process.getElapsedCpuTime()
            val rx = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
            val cpuPercent = if (lastWallMs > 0 && now > lastWallMs) {
                ((cpu - lastCpuMs).toDouble() / ((now - lastWallMs).toDouble() * cores) * 100.0).coerceIn(0.0, 100.0)
            } else null
            val download = if (lastWallMs > 0 && now > lastWallMs && rx >= 0 && lastRxBytes >= 0) {
                ((rx - lastRxBytes).coerceAtLeast(0L) * 1000L) / (now - lastWallMs)
            } else null
            lastWallMs = now
            lastCpuMs = cpu
            lastRxBytes = rx
            val stat = runCatching { StatFs(app.filesDir.absolutePath) }.getOrNull()
            return Snapshot(
                totalRamBytes = mem.totalMem,
                availRamBytes = mem.availMem,
                lowMemory = mem.lowMemory,
                appRamBytes = pss,
                appCpuPercent = cpuPercent,
                cores = cores,
                freeStorageBytes = stat?.availableBytes ?: 0L,
                totalStorageBytes = stat?.totalBytes ?: 0L,
                downloadBytesPerSec = download,
            )
        }
    }

    /**
     * Frees what ShontiNuvio holds in memory and can load again: the in-memory image cache, then asks every part of
     * the app that listens to trim its caches, then a garbage collection. Profiles, settings and downloads stay.
     * Returns how much ShontiNuvio's own memory went down, in bytes (0 when it did not).
     */
    fun freeAppMemory(context: Context): Long {
        val app = context.applicationContext
        val before = ownPss()
        runCatching { SingletonImageLoader.get(app).memoryCache?.clear() }
        @Suppress("DEPRECATION")
        runCatching { (app as? android.app.Application)?.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
        Runtime.getRuntime().gc()
        System.runFinalization()
        Runtime.getRuntime().gc()
        val after = ownPss()
        return (before - after).coerceAtLeast(0L)
    }

    private fun ownPss(): Long = runCatching {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        info.totalPss.toLong() * 1024L
    }.getOrDefault(0L)
}
