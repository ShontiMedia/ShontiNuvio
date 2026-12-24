package com.nuvio.tv.core.player

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        memory.record(SourceTraces("Addon", "4K", infoHash = "ABC", url = "https://cdn/1"))
        memory.record(SourceTraces("Addon", "4K", filename = "Film.mkv", url = "https://cdn/2"))
        assertTrue(memory.contains(stream("x", name = "4K", hash = "abc")))
        assertTrue(memory.contains(stream("y", name = "4K", filename = "Film.mkv")))
        // The same file from another service of the same add-on.
        assertFalse(memory.contains(stream("y", name = "4K TB", filename = "Film.mkv")))
    }

    @Test
    fun `another episode of the same pack is not a failed source`() {
        memory.record(SourceTraces("Addon", "4K", infoHash = "ABC", filename = "Show.S01E03.mkv"))
        assertTrue(memory.contains(stream("x", name = "4K", hash = "abc", filename = "Show.S01E03.mkv")))
        assertFalse(memory.contains(stream("x", name = "4K", hash = "abc", filename = "Show.S01E04.mkv")))
    }

    @Test
    fun `one that plays after all is forgotten`() {
        memory.record(SourceTraces.of(stream("a", filename = "Film.mkv")))
        assertTrue(memory.forget(SourceTraces("Addon", "Source", filename = "Film.mkv", url = "https://example.com/a")))
        assertFalse(memory.contains(stream("a", filename = "Film.mkv")))
        assertFalse(memory.forget(SourceTraces.of(stream("a"))))
    }

    @Test
    fun `it survives a restart without keeping links`() {
        memory.record(SourceTraces.of(stream("secret-key")))
        val saved = memory.saved()
        assertFalse("secret-key" in saved)
        val restored = FailedSourceMemory { time }.apply { restore(saved) }
        assertTrue(restored.contains(stream("secret-key")))
        FailedSourceMemory { time }.apply { restore("") }.let { assertFalse(it.contains(stream("a"))) }
    }

    private fun stream(id: String, name: String = "Source", hash: String? = null, filename: String? = null) = Stream(
        name = name, title = null, description = null, url = if (hash == null) "https://example.com/$id" else null,
        ytId = null, infoHash = hash, fileIdx = null, externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = null, countryWhitelist = null, proxyHeaders = null, filename = filename
        ),
        addonName = "Addon", addonLogo = null
    )
}
