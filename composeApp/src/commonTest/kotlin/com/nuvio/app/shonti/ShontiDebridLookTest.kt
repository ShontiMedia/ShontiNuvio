package com.nuvio.app.shonti

import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.debrid.DebridStreamFormatterDefaults
import com.nuvio.app.features.debrid.DebridStreamTemplateEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShontiDebridLookTest {
    private val engine = DebridStreamTemplateEngine()

    private val values = mapOf<String, Any?>(
        "stream.title" to "Inside Out 2",
        "stream.year" to 2024,
        "stream.resolution" to "1080p",
        "stream.quality" to "WEB-DL",
        "stream.visualTags" to listOf("HDR"),
        "stream.audioTags" to listOf("DD+"),
        "stream.audioChannels" to listOf("5.1"),
        "stream.languageEmojis" to listOf("🇬🇧", "🇮🇱"),
        "stream.releaseGroup" to "FLUX",
        "stream.filename" to "Inside.Out.2.2024.1080p.WEB-DL.mkv",
        "stream.seasonEpisode" to emptyList<String>(),
        "service.shortName" to "TB",
        "service.cached" to true,
        "addon.name" to "Shonti-Heb-Anime-Data",
    )

    @Test
    fun cachedTorBoxLooksLikeShontiDebrid() {
        assertEquals("🔹 1080p • TB • 🏆 מאוחסן", engine.render(ShontiDebridLook.name(hebrew = true), values))
        assertEquals("🔹 1080p • TB • 🏆 Cached", engine.render(ShontiDebridLook.name(hebrew = false), values))
        assertEquals("🔹 1080p • TB • ⏳ ממתין", engine.render(ShontiDebridLook.name(true), values + ("service.cached" to false)))
        val description = engine.render(ShontiDebridLook.description(), values)
        assertTrue(description.contains("🎬 Inside Out 2 (2024)"), description)
        assertTrue(description.contains("🗣️ 🇬🇧,🇮🇱"), description)
        assertTrue(description.contains("🧩 FLUX | Shonti-Heb-Anime-Data"), description)
        assertTrue(description.contains("📁 Inside.Out.2.2024.1080p.WEB-DL.mkv"), description)
        assertTrue(description.endsWith("We❤️Shonti"), description)
    }

    @Test
    fun onlyUntouchedTemplatesAreSwapped() {
        val own = DebridSettings(streamNameTemplate = "{stream.title}", streamDescriptionTemplate = "")
        assertEquals(own, ShontiDebridLook.apply(own))
        val blank = DebridSettings(streamNameTemplate = "", streamDescriptionTemplate = "")
        assertEquals(blank, ShontiDebridLook.apply(blank))
        val looked = ShontiDebridLook.apply(DebridSettings())
        assertTrue(looked.streamNameTemplate.contains("🔹 1080p"))
        assertTrue(looked.streamDescriptionTemplate.contains("We❤️Shonti"))
        assertTrue(ShontiDebridLook.apply(DebridSettings(streamNameTemplate = DebridStreamFormatterDefaults.LEGACY_NAME_TEMPLATE))
            .streamNameTemplate.contains("🔹 1080p"))
    }
}
