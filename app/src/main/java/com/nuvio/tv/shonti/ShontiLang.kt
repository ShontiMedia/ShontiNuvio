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
