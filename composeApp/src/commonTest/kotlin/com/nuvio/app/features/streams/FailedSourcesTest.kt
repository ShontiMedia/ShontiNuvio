package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FailedSourcesTest {
    private val hour = 60L * 60 * 1000
    private var time = 100 * hour
    private val memory = FailedSourceMemory { time }

    @Test
    fun `a failed source is remembered for six hours`() {
        memory.record(SourceTraces.of(stream("a")))
        assertTrue(memory.contains(stream("a")))
        assertFalse(memory.contains(stream("b")))
        time += 6 * hour - 1
        assertTrue(memory.contains(stream("a")))
        time += 1
        assertFalse(memory.contains(stream("a")))
    }

    @Test
    fun `it is known again by its file or hash when the link is new`() {
        val hash = "a".repeat(40)
        memory.record(SourceTraces("Addon", "4K", infoHash = hash, url = "https://cdn/1"))
        memory.record(SourceTraces("Addon", "4K", filename = "Film.mkv", url = "https://cdn/2"))
        assertTrue(memory.contains(stream("x", name = "4K", hash = hash.uppercase())))
        assertTrue(memory.contains(stream("y", name = "4K", filename = "Film.mkv")))
        // The same file from another service of the same add-on.
        assertFalse(memory.contains(stream("y", name = "4K TB", filename = "Film.mkv")))
    }

    @Test
    fun `another episode of the same pack is not a failed source`() {
        val hash = "b".repeat(40)
        memory.record(SourceTraces("Addon", "4K", infoHash = hash, filename = "Show.S01E03.mkv"))
        assertTrue(memory.contains(stream("x", name = "4K", hash = hash, filename = "Show.S01E03.mkv")))
        assertFalse(memory.contains(stream("x", name = "4K", hash = hash, filename = "Show.S01E04.mkv")))
    }

    @Test
    fun `one that plays after all is forgotten`() {
        memory.record(SourceTraces.of(stream("a", filename = "Film.mkv")))
        assertTrue(memory.forget(SourceTraces("Addon", "Source", filename = "Film.mkv", url = "https://example.com/a")))
        assertFalse(memory.contains(stream("a", filename = "Film.mkv")))
    }

    @Test
    fun `it survives a restart without keeping links`() {
        memory.record(SourceTraces.of(stream("secret-key")))
        val saved = memory.saved()
        assertFalse("secret-key" in saved)
        assertTrue(FailedSourceMemory { time }.apply { restore(saved) }.contains(stream("secret-key")))
        assertFalse(FailedSourceMemory { time }.apply { restore("") }.contains(stream("a")))
    }

    @Test
    fun `failed ones go last and both parts keep their order`() {
        assertEquals(listOf(1, 3, 5, 2, 4), listOf(1, 2, 3, 4, 5).failedLast { it % 2 == 0 })
    }

    @Test
    fun `auto-play takes a failed source only when nothing else is left`() {
        val failed = stream("auto-play-failed")
        val other = stream("auto-play-other")
        FailedSources.record(SourceTraces.of(failed))
        try {
            assertEquals(listOf(other, failed), autoPlay(failed, other))
            assertEquals(listOf(failed), autoPlay(failed))
        } finally {
            FailedSources.forget(SourceTraces.of(failed))
        }
        assertEquals(listOf(failed, other), autoPlay(failed, other))
    }

    private fun autoPlay(vararg streams: StreamItem) = StreamAutoPlaySelector.evaluateAutoPlayStream(
        streams = streams.toList(),
        mode = StreamAutoPlayMode.FIRST_STREAM,
        regexPattern = "",
        source = StreamAutoPlaySource.ALL_SOURCES,
        installedAddonNames = setOf("Addon"),
        selectedAddons = emptySet(),
        selectedPlugins = emptySet(),
    ).readyStreams

    private fun stream(id: String, name: String = "Source", hash: String? = null, filename: String? = null) = StreamItem(
        name = name,
        url = if (hash == null) "https://example.com/$id" else null,
        infoHash = hash,
        addonName = "Addon",
        addonId = "addon",
        behaviorHints = StreamBehaviorHints(filename = filename),
    )
}
