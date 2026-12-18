package com.nuvio.app.shonti

/**
 * ShontiNuvio English install (owner 2026-12-18): ShontiNuvio-Mobile-English APKs (Android) and
 * ShontiNuvio-Mobile-English.ipa (iPhone) start fully in English: app language, Shonti titles and catalogs,
 * Live TV names, English subtitles first. They are the same build as the Hebrew files with one marker added in CI
 * (Android: assets/shonti_edition.txt = "en", re-signed with the same key; iPhone: Info.plist ShontiEdition = "en").
 * The edition is read on the first start and kept, so the install stays English after in-app updates.
 */
internal expect object ShontiEdition {
    val isEnglish: Boolean
}

/** The app language a fresh install starts in: Hebrew, or English for the English install. */
internal val shontiDefaultAppLanguageCode: String
    get() = if (ShontiEdition.isEnglish) "en" else "he"
