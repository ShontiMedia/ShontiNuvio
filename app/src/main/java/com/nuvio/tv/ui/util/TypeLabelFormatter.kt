package com.nuvio.tv.ui.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R

/**
 * ShontiNuvio: a few Shonti catalogs use Hebrew type keys (the key must stay as it is, the add-on is asked by it).
 * When the app is not in Hebrew (English mode, English install) they are shown in English.
 */
private val SHONTI_HEBREW_TYPES = mapOf(
    "אנימה" to "Anime",
    "VOD ישראלי" to "Israeli VOD",
    "ישראלי" to "Israeli",
    "ילדים" to "Kids",
    "ערוצים" to "Channels",
    "ספורט" to "Sports",
    "מוזיקה" to "Music",
    "הסכתים" to "Podcasts",
)

/** The English name of a Shonti Hebrew type key while the app is not in Hebrew, else null. */
fun shontiEnglishTypeLabel(value: String): String? =
    if (com.nuvio.tv.shonti.ShontiLang.isHebrew) null else SHONTI_HEBREW_TYPES[value.trim()]

fun formatAddonTypeLabel(value: String): String {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return ""
    shontiEnglishTypeLabel(trimmed)?.let { return it }
    return trimmed.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase() else ch.toString()
    }
}

fun localizedContentType(context: Context, contentType: String?): String = when (contentType?.lowercase()?.trim()) {
    "movie" -> context.getString(R.string.type_movie)
    "series" -> context.getString(R.string.type_series)
    "tv" -> "TV"
    else -> contentType?.let { formatAddonTypeLabel(it) } ?: ""
}

@Composable
fun localizedContentType(contentType: String?): String {
    val context = LocalContext.current
    return localizedContentType(context, contentType)
}
