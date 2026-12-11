package com.nuvio.tv.shonti

import android.content.Context
import com.nuvio.tv.features.telegram.TelegramRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * ShontiNuvio: keeps the app's storage small and lets the viewer free it from the Shonti settings page without losing
 * the sign-in (Android's "Clear data" signs out of everything). Sign-in, settings, profiles, Live TV lists and the
 * Telegram session are never touched here.
 */
object ShontiStorage {
    /** Folders in the cache folder that stay: the player's own cache (sized in settings) and the torrent engine. */
    private val KEPT_CACHE_DIRS = setOf("nuvio_vod_cache", "nuvio-engine")

    /** Half-written downloads left when the app was closed in the middle of one. */
    private const val STALE_PART_MS = 60 * 60 * 1000L
    private const val IN_USE_PART_MS = 2 * 60 * 1000L

    data class Usage(val dataBytes: Long, val cacheBytes: Long)

    suspend fun usage(context: Context): Usage = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val cache = sizeOf(app.cacheDir) + sizeOf(app.codeCacheDir)
        // "lib" links to the app's own native libraries, which Android counts as app size, not data.
        val data = File(app.applicationInfo.dataDir).listFiles()
            ?.filterNot { it.name in setOf("cache", "code_cache", "lib") }
            ?.sumOf { sizeOf(it) } ?: 0L
        Usage(dataBytes = data, cacheBytes = cache)
    }

    data class Entry(val label: String, val bytes: Long)

    /**
     * What the app keeps, folder by folder (biggest first), so the viewer can photograph it for us:
     * the top folders of app data, with files/ and cache/ opened one level down.
     */
    suspend fun breakdown(context: Context): List<Entry> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val root = File(app.applicationInfo.dataDir)
        val entries = mutableListOf<Entry>()
        root.listFiles()?.forEach { top ->
            when (top.name) {
                "lib" -> Unit
                "files", "cache" -> {
                    top.listFiles()?.forEach { child -> entries += Entry("${top.name}/${child.name}", sizeOf(child)) }
                }
                else -> entries += Entry(top.name, sizeOf(top))
            }
        }
        entries.filter { it.bytes >= 64 * 1024 }.sortedByDescending { it.bytes }.take(16)
    }

    /** Frees what can be fetched again. Returns the bytes freed. */
    suspend fun clear(context: Context): Long = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        var freed = 0L
        freed += runCatching { TelegramRepository.clearCache() }.getOrDefault(0L)
        app.cacheDir.listFiles()?.forEach { child ->
            if (child.name in KEPT_CACHE_DIRS || child.name == "tdlib_files") return@forEach
            freed += deleteFilesKeepingFolders(child)
        }
        // Not the newest ones: a list being imported right now writes its .tmp, and losing it loses the list.
        freed += sweepStaleParts(app, maxAgeMs = IN_USE_PART_MS)
        freed
    }

    /** At start, off the main thread: removes half-written downloads an earlier run left in app data. */
    fun sweepOnStart(context: Context) {
        val app = context.applicationContext
        Thread({ runCatching { sweepStaleParts(app, STALE_PART_MS) } }, "ShontiStorageSweep").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    private fun sweepStaleParts(app: Context, maxAgeMs: Long): Long {
        val now = System.currentTimeMillis()
        var freed = 0L
        listOf(File(app.filesDir, "live_tv"), File(app.filesDir, "updates"), File(app.filesDir, "reshaped_sync")).forEach { dir ->
            dir.walkBottomUp()
                .filter { it.isFile && (it.name.endsWith(".part") || it.name.endsWith(".tmp")) }
                .filter { maxAgeMs <= 0L || now - it.lastModified() > maxAgeMs }
                .forEach { file ->
                    val size = file.length()
                    if (file.delete()) freed += size
                }
        }
        return freed
    }

    /** Folders stay, so caches that are open (images, subtitles) can keep writing into them. */
    private fun deleteFilesKeepingFolders(root: File): Long {
        if (root.isFile) {
            val size = root.length()
            return if (root.delete()) size else 0L
        }
        var freed = 0L
        root.walkBottomUp().filter { it.isFile }.forEach { file ->
            val size = file.length()
            if (file.delete()) freed += size
        }
        return freed
    }

    private fun sizeOf(root: File?): Long {
        if (root == null || !root.exists()) return 0L
        return runCatching { root.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
    }

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        // Left-to-right isolate: in Hebrew text "8.3 MB" otherwise shows as "MB 8.3".
        return "\u2066" + when {
            mb >= 1024 -> String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 10 -> String.format(java.util.Locale.US, "%.0f MB", mb)
            else -> String.format(java.util.Locale.US, "%.1f MB", mb)
        } + "\u2069"
    }
}
