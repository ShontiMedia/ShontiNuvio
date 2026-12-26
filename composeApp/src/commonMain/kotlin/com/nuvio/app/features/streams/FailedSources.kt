package com.nuvio.app.features.streams

import com.nuvio.app.features.usenet.UsenetText
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.shonti.ShontiStorage
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Sources that did not open on this phone in the last 6 hours, as on the TV (after NuvioAlpha's FailedSources.kt,
 * GPL-3). Auto-play, "best for this device" and the move to the next source leave them for last. The sources list
 * keeps its own order (owner order rules), and a source that plays after all is forgotten here.
 *
 * Usenet keeps its own memory, see [com.nuvio.app.features.usenet.UnplayableReleases].
 */
object FailedSources {
    private const val KEY = "failed_sources"

    private val lock = SynchronizedObject()
    private val memory by lazy {
        FailedSourceMemory().apply { restore(ShontiStorage.getString(KEY).orEmpty()) }
    }

    fun contains(stream: StreamItem): Boolean = synchronized(lock) { memory.contains(stream) }

    internal fun record(source: SourceTraces) = synchronized(lock) {
        if (memory.record(source)) save()
    }

    internal fun forget(source: SourceTraces) = synchronized(lock) {
        if (memory.forget(source)) save()
    }

    private fun save() = ShontiStorage.putString(KEY, memory.saved())
}

/** What a source can be known by. The link alone will not do: debrid services give a new one each time. */
internal data class SourceTraces(
    val addonName: String?,
    val name: String?,
    val infoHash: String? = null,
    val filename: String? = null,
    val url: String? = null,
    val description: String? = null,
) {
    // Links may hold keys to an account, so only a digest is kept.
    private fun trace(kind: String, value: String?): String? =
        value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?.let { UsenetText.sha256Hex("$kind|$addonName|$name|$it").take(20) }

    /** All of them, for the source that failed or played. */
    fun all(): List<String> = listOfNotNull(
        trace("hash", infoHash), trace("file", filename), trace("url", url), trace("text", description),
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
        fun of(stream: StreamItem) = SourceTraces(
            addonName = stream.addonName,
            name = stream.streamLabel,
            infoHash = stream.p2pInfoHash,
            filename = stream.behaviorHints.filename,
            url = stream.playableDirectUrl,
            description = stream.streamSubtitle,
        )
    }
}

/** The list behind [FailedSources]: traces and when they failed, oldest first. */
internal class FailedSourceMemory(private val now: () -> Long = WatchProgressClock::nowEpochMs) {
    private val failedAt = LinkedHashMap<String, Long>()

    fun contains(stream: StreamItem): Boolean {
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
        val time = now()
        failedAt.entries.removeAll { time - it.value !in 0 until KEPT_MS }
    }

    private companion object {
        const val KEPT_MS = 6L * 60 * 60 * 1000
        const val MAX_TRACES = 400
    }
}

/** The same list with the [failed] ones last; both parts keep their order. */
internal fun <T> List<T>.failedLast(failed: (T) -> Boolean): List<T> {
    val (bad, good) = partition(failed)
    return if (bad.isEmpty()) this else good + bad
}
