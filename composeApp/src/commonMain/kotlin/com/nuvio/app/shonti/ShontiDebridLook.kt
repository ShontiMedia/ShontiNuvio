package com.nuvio.app.shonti

import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.debrid.DebridStreamFormatterDefaults

/**
 * Owner ask 2026-12-19: a file the app's own debrid turns into "FHD TB Instant" (a free / Shonti Data torrent checked
 * against the user's TorBox, Real-Debrid, ... in Settings > Debrid) looks like a Shonti Debrid card: the same
 * resolution badge, "🏆 מאוחסן" / "⏳ ממתין", and the same lines (title, episode, audio languages, quality, sound,
 * release group | add-on, size, file name, We❤️Shonti).
 *
 * Only the untouched default templates (and the older defaults) are swapped, so a viewer who wrote their own in the web editor keeps them.
 * The words follow the app language (Hebrew or English), like the English twin of our AIOStreams formatter.
 */
object ShontiDebridLook {
    /** [settings] with our look in place of the default name / description templates (debrid files only). */
    /** Only when the name template is untouched, so a viewer's own (or blank, "keep the add-on's text") setup stays. */
    fun apply(settings: DebridSettings): DebridSettings {
        val name = nameTemplate(settings.streamNameTemplate)
        if (name == settings.streamNameTemplate) return settings
        return settings.copy(
            streamNameTemplate = name,
            streamDescriptionTemplate = descriptionTemplate(settings.streamDescriptionTemplate),
        )
    }

    private val defaultNames = setOf(
        DebridStreamFormatterDefaults.NAME_TEMPLATE,
        DebridStreamFormatterDefaults.PREVIOUS_NAME_TEMPLATE,
        DebridStreamFormatterDefaults.LEGACY_NAME_TEMPLATE,
    )
    private val defaultDescriptions = setOf(
        DebridStreamFormatterDefaults.DESCRIPTION_TEMPLATE,
        DebridStreamFormatterDefaults.LEGACY_DESCRIPTION_TEMPLATE,
    )

    fun nameTemplate(saved: String): String = if (saved in defaultNames) name(ShontiLang.isHebrew) else saved

    fun descriptionTemplate(saved: String): String = if (saved in defaultDescriptions) description() else saved

    fun name(hebrew: Boolean): String {
        val cached = if (hebrew) "🏆 מאוחסן" else "🏆 Cached"
        val waiting = if (hebrew) "⏳ ממתין" else "⏳ Waiting"
        return """{stream.resolution::=2160p["💎 4K"||""]}{stream.resolution::=1440p["👑 2K"||""]}""" +
            """{stream.resolution::=1080p["🔹 1080p"||""]}{stream.resolution::=720p["🔸 720p"||""]}""" +
            """{stream.resolution::=576p["▪️ 576p"||""]}{stream.resolution::=480p["🚫 480p"||""]}""" +
            """{stream.resolution::exists[""||"❓"]}""" +
            """{service.shortName::exists[" • {service.shortName}"||""]}""" +
            """{service.cached::istrue[" • $cached"||""]}{service.cached::isfalse[" • $waiting"||""]}"""
    }

    fun description(): String = listOf(
        """{stream.title::exists["🎬 {stream.title}"||""]}{stream.year::exists[" ({stream.year})"||""]}""",
        """{stream.seasonEpisode::exists["📅 {stream.seasonEpisode::join(' ')}"||""]}""",
        // "🗣️ 🇬🇧,🇮🇱" like our AIOStreams card, so the Hebrew-audio-first order (ShontiSourceTiers) sees it.
        """{stream.languageEmojis::exists["🗣️ {stream.languageEmojis::join(',')}"||""]}""",
        """{stream.quality::exists["🎥 {stream.quality} "||""]}{stream.visualTags::exists["🔆 {stream.visualTags::join(' | ')}"||""]}""",
        """{stream.audioTags::exists["🎧 {stream.audioTags::join(' | ')} "||""]}{stream.audioChannels::exists["{stream.audioChannels::join(' | ')}"||""]}""",
        """{stream.releaseGroup::exists["🧩 {stream.releaseGroup} | "||""]}{addon.name}""",
        """{stream.size::>0["📦 {stream.size::bytes}"||""]}""",
        """{stream.filename::exists["📁 {stream.filename}"||""]}""",
        "We❤️Shonti",
    ).joinToString("\n")
}
