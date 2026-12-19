package com.nuvio.tv.shonti

import com.nuvio.tv.core.debrid.DebridStreamFormatterDefaults
import com.nuvio.tv.core.debrid.DebridStreamTemplateEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun cachedTorBoxLooksLikeShontiDebrid() {
        assertEquals("🔹 1080p • TB • 🏆 מאוחסן", engine.render(ShontiDebridLook.name(hebrew = true), values))
        assertEquals("🔹 1080p • TB • 🏆 Cached", engine.render(ShontiDebridLook.name(hebrew = false), values))
        assertEquals("🔹 1080p • TB • ⏳ ממתין", engine.render(ShontiDebridLook.name(true), values + ("service.cached" to false)))
        val description = engine.render(ShontiDebridLook.description(), values)
        assertTrue(description, description.contains("🎬 Inside Out 2 (2024)"))
        assertTrue(description, description.contains("🗣️ 🇬🇧,🇮🇱"))
        assertTrue(description, description.contains("🧩 FLUX | Shonti-Heb-Anime-Data"))
        assertTrue(description, description.contains("📁 Inside.Out.2.2024.1080p.WEB-DL.mkv"))
        assertTrue(description, description.endsWith("We❤️Shonti"))
    }

    @Test fun ownTemplatesAreKept() {
        assertEquals("{stream.title}", ShontiDebridLook.nameTemplate("{stream.title}"))
        assertTrue(ShontiDebridLook.nameTemplate(DebridStreamFormatterDefaults.NAME_TEMPLATE).contains("1080p"))
    }
}
