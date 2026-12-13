package com.nuvio.app.shonti

import androidx.compose.ui.text.intl.Locale

/**
 * ShontiNuvio: the language our own texts follow. Locale.current is the app language the resources use too
 * (Android: AppCompat app locale; iPhone: AppleLanguages), so Hebrew here = the app is in Hebrew. Any other
 * language gets English, so nothing of ours stays in Hebrew when the viewer picked English.
 */
object ShontiLang {
    val isHebrew: Boolean
        get() = Locale.current.language.lowercase().let { it == "he" || it == "iw" }
}

/** [he] when the app is in Hebrew, otherwise [en]. */
fun heEn(he: String, en: String): String = if (ShontiLang.isHebrew) he else en
