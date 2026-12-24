package com.nuvio.tv.core.player

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nuvio.tv.domain.model.Stream
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sources that did not open on this device in the last 6 hours (after NuvioAlpha's FailedSources.kt, GPL-3).
 * Auto-play and "best for this screen" leave them for last. The sources list keeps its own order (owner
 * order rules), and a source that plays after all is forgotten here.
 *
 * Usenet keeps its own memory, see [com.nuvio.tv.core.usenet.UnplayableReleases].
 */
object FailedSources {
    private const val PREFS = "failed_sources"
    private const val KEY = "recent"

    private val memory = FailedSourceMemory()
    private var prefs: SharedPreferences? = null
    private val changes = MutableStateFlow(0)

    /** Goes up when a source is remembered or forgotten, so that a shown pick can be made again. */
    val revision: StateFlow<Int> = changes.asStateFlow()

    /** Reads what failed before the app was closed; call off the main thread. */
    @Synchronized
    fun load(context: Context) {
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        memory.restore(store.getString(KEY, null).orEmpty())
    }

    @Synchronized
    fun contains(stream: Stream): Boolean = memory.contains(stream)

    @Synchronized
    internal fun record(source: SourceTraces) {
        if (memory.record(source)) save()
    }

    @Synchronized
    internal fun forget(source: SourceTraces) {
        if (memory.forget(source)) save()
    }

    private fun save() {
        prefs?.edit()?.putString(KEY, memory.saved())?.apply()
        changes.value++
    }

    /** Without a working connection nothing opens, which says nothing about the source. */
    internal fun isOnline(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
}

/** What a source can be known by. The link alone will not do: debrid services give a new one each time. */
internal data class SourceTraces(
    val addonName: String?,
    val name: String?,
    val infoHash: String? = null,
    val filename: String? = null,
    val url: String? = null,
    val description: String? = null
) {
    private fun trace(kind: String, value: String?): String? =
        value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { digest("$kind|$addonName|$name|$it") }

    /** All of them, for the source that failed or played. */
    fun all(): List<String> = listOfNotNull(
        trace("hash", infoHash), trace("file", filename), trace("url", url), trace("text", description)
    )

    /**
     * The ones to look a listed source up by: its text only when nothing better is known. The hash counts only
     * without a file name: every episode of a season pack has the same hash, and one bad file is not the pack.
     */
    fun forLookup(): List<String> {
        val file = trace("file", filename)
        return listOfNotNull(file ?: trace("hash", infoHash), trace("url", url))
            .ifEmpty { listOfNotNull(trace("text", description)) }
    }

    companion object {
        fun of(stream: Stream) = SourceTraces(
            addonName = stream.addonName,
            name = stream.name ?: stream.addonName,
            infoHash = stream.getEffectiveInfoHash(),
            filename = stream.behaviorHints?.filename,
            url = stream.getStreamUrl(),
            description = stream.description
        )

        /** Links may hold keys to an account, so only a digest is kept. */
        private fun digest(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                .take(10).joinToString("") { "%02x".format(it) }
    }
}

/** The list behind [FailedSources]: traces and when they failed, oldest first. */
internal class FailedSourceMemory(private val now: () -> Long = System::currentTimeMillis) {
    private val failedAt = LinkedHashMap<String, Long>()

    fun contains(stream: Stream): Boolean {
        dropOld()
        return failedAt.isNotEmpty() && SourceTraces.of(stream).forLookup().any { it in failedAt }
    }

    fun record(source: SourceTraces): Boolean {
        val traces = source.all().ifEmpty { return false }
        dropOld()
        traces.forEach {
            failedAt.remove(it)
            failedAt[it] = now()
        }
        while (failedAt.size > MAX_TRACES) failedAt.remove(failedAt.keys.first())
        return true
    }

    fun forget(source: SourceTraces): Boolean {
        if (failedAt.isEmpty()) return false
        return source.all().count { failedAt.remove(it) != null } > 0
    }

    fun saved(): String = failedAt.entries.joinToString(",") { "${it.key}:${it.value}" }

    fun restore(saved: String) {
        failedAt.clear()
        saved.split(',').forEach { entry ->
            val at = entry.substringAfter(':', "").toLongOrNull() ?: return@forEach
            failedAt[entry.substringBefore(':')] = at
        }
        dropOld()
    }

    private fun dropOld() {
        // A time still to come means the clock was changed.
        failedAt.values.removeAll { now() - it !in 0 until KEPT_MS }
    }

    private companion object {
        const val KEPT_MS = 6L * 60 * 60 * 1000
        const val MAX_TRACES = 400
    }
}
