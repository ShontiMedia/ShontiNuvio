package com.nuvio.tv.core.device

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Device memory tier from physical RAM (not heap size: largeHeap reports ~512MB on a 2GB box
 * and on an 8GB one alike). Adapted from hackerslash/NuvioTV-Lite (GPL-3.0) for ShontiNuvio:
 * many of our users run 1-2GB Fire TV sticks and Xiaomi boxes.
 *
 * [init] runs from NuvioApplication.onCreate before anything reads it. An unknown tier counts
 * as low-RAM: over-budgeting a 2GB box gets the process killed, under-budgeting 8GB does not.
 */
object DeviceMemoryTier {
    /** 1.5GB sticks report ~1.4GB of totalMem, so this cut leaves 2GB boxes out. */
    private const val LOW_RAM_THRESHOLD_MB = 1600L

    /** 2GB devices report ~1.8GB of totalMem, so the cut sits above that. */
    private const val CONSTRAINED_THRESHOLD_MB = 2560L
    private const val BYTES_PER_MB = 1024L * 1024L

    private class Tier(val totalRamBytes: Long, val isLowRam: Boolean, val isConstrained: Boolean)

    @Volatile
    private var tier: Tier? = null

    fun init(context: Context) {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val totalRamBytes = activityManager
            ?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo).totalMem }
            ?.takeIf { it > 0L }
            ?: ramFromMemInfo()
        val totalRamMb = totalRamBytes / BYTES_PER_MB
        // isLowRamDevice is opt-in and false on most 2GB TV boxes, so physical RAM backs it up.
        val isLowRamDevice = activityManager?.isLowRamDevice == true
        tier = Tier(
            totalRamBytes = totalRamBytes,
            isLowRam = computeIsLowRam(totalRamMb, isLowRamDevice),
            isConstrained = computeIsConstrained(totalRamMb, isLowRamDevice)
        )
    }

    internal fun computeIsLowRam(totalRamMb: Long, isLowRamDevice: Boolean): Boolean =
        isLowRamDevice || totalRamMb in 1..LOW_RAM_THRESHOLD_MB

    internal fun computeIsConstrained(totalRamMb: Long, isLowRamDevice: Boolean): Boolean =
        isLowRamDevice || totalRamMb in 1..CONSTRAINED_THRESHOLD_MB

    /** Physical RAM in bytes, or 0 when [init] has not run or the device reports nothing. */
    val totalRamBytes: Long get() = tier?.totalRamBytes ?: 0L

    /** 1-1.5GB class. */
    val isLowRam: Boolean get() = tier?.isLowRam ?: true

    /** 2GB class and below. */
    val isConstrained: Boolean get() = tier?.isConstrained ?: true

    /**
     * Ceiling on addon stream/subtitle fetches running at once. Each holds a response body, its
     * parsed DTOs and the mapped list at the same time, so 20 addons peaked at 20 of those.
     */
    val streamFetchConcurrency: Int
        get() = when {
            isLowRam -> 3
            isConstrained -> 6
            else -> 8
        }

    /**
     * Plugin scrapers running at once. Each holds its own pages, threads and listeners; ten together can fill a
     * small box's memory and freeze the screen (numbers from ysosrs123/NuvioTV-Fork, GPL-3.0).
     */
    val pluginScraperConcurrency: Int get() = computePluginScraperConcurrency(isLowRam, isConstrained)

    internal fun computePluginScraperConcurrency(lowRam: Boolean, constrained: Boolean): Int = when {
        lowRam -> 3
        constrained -> 6
        else -> 10
    }

    /** Home catalog rows loading at once. */
    val catalogLoadConcurrency: Int get() = if (isLowRam) 2 else 3

    private fun ramFromMemInfo(): Long = try {
        File("/proc/meminfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("MemTotal") }
                ?.let { Regex("\\d+").find(it)?.value?.toLong()?.times(1024L) }
                ?: 0L
        }
    } catch (_: Exception) {
        0L
    }
}
