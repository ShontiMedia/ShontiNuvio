package com.nuvio.tv.shonti

import java.util.Locale

/**
 * ShontiNuvio: the language our own texts follow. The app UI language (Settings, Appearance, Language) is set as the
 * default locale before any screen is drawn (MainActivity.attachBaseContext), so Hebrew here = the app is in Hebrew.
 * Any other language gets English, so nothing of ours stays in Hebrew when the viewer picked English.
 * Texts in res/ go through values/ (English) + values-iw/ (Hebrew); [heEn] is for the few texts built in code.
 */
object ShontiLang {
    val isHebrew: Boolean
        get() = Locale.getDefault().language.lowercase().let { it == "he" || it == "iw" }
}

/** [he] when the app is in Hebrew, otherwise [en]. */
fun heEn(he: String, en: String): String = if (ShontiLang.isHebrew) he else en

private const val SHONTI_PLAYLIST = "https://shonti-nuvio.dev/api/public/shonti-tv/playlist.m3u"
private const val SHONTI_MUSIC = "https://shonti-nuvio.dev/api/public/music"

/**
 * Our own server links in the app language: the Shonti TV playlist takes ?lang=en (English channel and group
 * names, same tvg-ids and stream links) and Shonti Music has an English twin at /music/en. Saved links stay the
 * Hebrew ones, so switching the language back and forth needs no migration. Any other link is returned as is.
 */
fun shontiLocalUrl(url: String): String {
    if (ShontiLang.isHebrew) return url
    if (url.equals(SHONTI_PLAYLIST, ignoreCase = true)) return "$url?lang=en"
    if (url.startsWith("$SHONTI_MUSIC/") && !url.startsWith("$SHONTI_MUSIC/en/")) {
        return "$SHONTI_MUSIC/en/" + url.removePrefix("$SHONTI_MUSIC/")
    }
    return url
}
