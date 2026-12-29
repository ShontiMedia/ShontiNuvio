package com.nuvio.tv.ui.screens.settings

import java.text.Normalizer
import java.util.Locale

/** A setting with its texts in the app language. [otherTexts] also counts in a search but is not shown. */
internal data class SettingsSearchItem(
    val entry: SettingsSearchEntry,
    val title: String,
    val path: String,
    val description: String = "",
    val otherTexts: String = ""
) {
    private val titleKey = searchKey(title)
    private val pathKey = searchKey(path)
    private val restKey = searchKey("$description $otherTexts")

    /** Lower is closer to what was typed; null when a word is missing. */
    fun rank(query: String, words: List<String>): Int? = when {
        titleKey == query -> 0
        titleKey.startsWith(query) -> 1
        words.all { " $titleKey".contains(" $it") } -> 2
        words.all { it in titleKey } -> 3
        words.all { it in titleKey || it in pathKey } -> 4
        words.all { it in titleKey || it in pathKey || it in restKey } -> 5
        else -> null
    }
}

internal const val SETTINGS_SEARCH_MIN_LENGTH = 2
private const val SETTINGS_SEARCH_MAX_RESULTS = 40

private val marks = Regex("""\p{M}+""")
private val quotes = Regex("""["'`\u05F3\u05F4\u2018\u2019\u201C\u201D]""")
private val separators = Regex("""[^\p{L}\p{N}]+""")

/** Text without vowel points, accents, quotes and punctuation, so typing on a TV keyboard need not be exact. */
internal fun searchKey(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(marks, "")
        .replace(quotes, "")
        .replace(separators, " ")
        .trim()
        .lowercase(Locale.ROOT)

internal fun searchSettings(items: List<SettingsSearchItem>, typed: String): List<SettingsSearchItem> {
    val query = searchKey(typed)
    if (query.length < SETTINGS_SEARCH_MIN_LENGTH) return emptyList()
    val words = query.split(' ')
    return items
        .mapNotNull { item -> item.rank(query, words)?.let { it to item } }
        .sortedBy { it.first }
        .map { it.second }
        .distinctBy { it.title to it.path }
        .take(SETTINGS_SEARCH_MAX_RESULTS)
}
