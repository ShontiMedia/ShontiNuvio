// Ported from Notflix (DaoeZ/notflix, GPL-3.0), 2026-12-18.
package com.nuvio.tv.ui.screens.search

import java.text.Normalizer
import java.util.Locale

private val SMART_DIACRITICS = Regex("""\p{M}+""")
private val SMART_WORD_SPLIT = Regex("""[^\p{L}\p{N}]+""")
private val SMART_LEADING_ARTICLE = Regex("^(the|el|la|los|las|un|una) ")
private val SMART_SEGMENT_SPLIT = Regex("""\s*[,:\-–—/|]+\s*""")
private val SMART_MULTI_SPACE = Regex("""\s+""")

private val SMART_STOPWORDS = setOf(
    // Spanish
    "el", "la", "los", "las", "un", "una", "unos", "unas",
    "de", "del", "al", "en", "y", "e", "o", "u", "a", "por", "para", "con", "sin", "su", "sus",
    // English
    "the", "a", "an", "of", "in", "on", "at", "to", "and", "or", "for", "with", "from", "by"
)

/** Lowercases, strips diacritics and collapses punctuation to single spaces. */
internal fun cleanSearchText(text: String): String =
    SMART_DIACRITICS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
        .replace(SMART_WORD_SPLIT, " ")
        .replace(SMART_MULTI_SPACE, " ")
        .trim()

internal fun tokenizeSearchText(text: String): List<String> =
    cleanSearchText(text).split(' ').filter { it.isNotEmpty() }

/**
 * Generates up to [maxFallbacks] smarter retry queries when a literal search yields too few hits
 * (e.g. "Desprotegida, el crimen de Pazos" -> "Desprotegida el crimen de Pazos",
 * "el crimen de Pazos", "Desprotegida").
 */
internal fun notflixSmartQueryCandidates(rawQuery: String, maxFallbacks: Int = 3): List<String> {
    val trimmed = rawQuery.trim()
    if (trimmed.length < 3) return emptyList()

    val seen = LinkedHashSet<String>()
    val result = mutableListOf<String>()
    val originalKey = cleanSearchText(trimmed)

    fun addCandidate(candidate: String) {
        val cleanedDisplay = candidate.trim().replace(SMART_MULTI_SPACE, " ")
        val key = cleanSearchText(cleanedDisplay)
        if (key.length < 3 || key == originalKey || !seen.add(key)) return
        result += cleanedDisplay
    }

    // 1. Strip punctuation if the user typed commas, colons, dashes, etc.
    val punctuationFree = trimmed.replace(SMART_WORD_SPLIT, " ").replace(SMART_MULTI_SPACE, " ").trim()
    if (!punctuationFree.equals(trimmed, ignoreCase = true) && punctuationFree.length >= 3) {
        // Keep punctuation-free form as first fallback even though cleanSearchText matches originalKey.
        seen.add(originalKey)
        result += punctuationFree
    }

    // 2. Split on subtitle separators (",", ":", "-", "|", "/") — longest/most specific first.
    val segments = trimmed.split(SMART_SEGMENT_SPLIT)
        .map { it.trim() }
        .filter { cleanSearchText(it).length >= 4 }
    if (segments.size > 1) {
        segments.sortedByDescending { significantTokens(it).size * 10 + it.length }
            .forEach(::addCandidate)
    }

    // 3. For long multi-word queries without punctuation (e.g. voice search "desprotegida el crimen de pazos"),
    //    try distinctive keyword subsets and the trailing/leading chunks.
    val allTokens = tokenizeSearchText(trimmed)
    val sigTokens = significantTokens(trimmed)
    if (allTokens.size >= 4) {
        // Drop the first word (often a prefix/series label) and keep the rest.
        addCandidate(allTokens.drop(1).joinToString(" "))
        // First distinctive word if it's long enough (e.g. "desprotegida").
        sigTokens.firstOrNull { it.length >= 6 }?.let(::addCandidate)
    }
    if (sigTokens.size >= 3) {
        // Top 2 longest distinctive keywords (e.g. "desprotegida pazos" or "crimen pazos").
        val topTwo = sigTokens.sortedByDescending { it.length }.take(2)
        // Preserve original order of those two words.
        val ordered = sigTokens.filter { it in topTwo }.distinct().take(2)
        if (ordered.size == 2) addCandidate(ordered.joinToString(" "))
    }

    return result.take(maxFallbacks)
}

private fun significantTokens(text: String): List<String> =
    tokenizeSearchText(text).filter { it.length >= 3 && it !in SMART_STOPWORDS }

/**
 * Bounded Damerau-Levenshtein distance (supports single-character typos and adjacent transpositions).
 * Returns [maxDistance] + 1 immediately when the distance exceeds [maxDistance].
 */
internal fun boundedEditDistance(a: String, b: String, maxDistance: Int): Int {
    if (a == b) return 0
    val lenA = a.length
    val lenB = b.length
    if (kotlin.math.abs(lenA - lenB) > maxDistance) return maxDistance + 1
    if (lenA == 0) return lenB
    if (lenB == 0) return lenA

    val prevPrev = IntArray(lenB + 1)
    var prev = IntArray(lenB + 1) { it }
    var curr = IntArray(lenB + 1)

    for (i in 1..lenA) {
        curr[0] = i
        var rowMin = curr[0]
        val ca = a[i - 1]
        for (j in 1..lenB) {
            val cb = b[j - 1]
            val cost = if (ca == cb) 0 else 1
            var value = minOf(
                prev[j] + 1,
                curr[j - 1] + 1,
                prev[j - 1] + cost
            )
            if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                value = minOf(value, prevPrev[j - 2] + 1)
            }
            curr[j] = value
            if (value < rowMin) rowMin = value
        }
        if (rowMin > maxDistance) return maxDistance + 1
        prev.copyInto(prevPrev)
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[lenB]
}

internal fun maxTypoDistance(tokenLength: Int): Int = when {
    tokenLength >= 7 -> 2
    tokenLength >= 4 -> 1
    else -> 0
}

internal fun tokenMatchesFuzzy(queryToken: String, titleToken: String): Boolean {
    if (titleToken.startsWith(queryToken)) return true
    if (queryToken.length >= 4 && titleToken.contains(queryToken)) return true
    val maxDist = maxTypoDistance(queryToken.length)
    if (maxDist == 0) return false
    if (boundedEditDistance(queryToken, titleToken, maxDist) <= maxDist) return true
    // Also allow typo in a prefix of a longer title word (e.g. "desprotej" vs "desprotegida").
    if (titleToken.length > queryToken.length && queryToken.length >= 5) {
        val prefix = titleToken.substring(0, queryToken.length)
        if (boundedEditDistance(queryToken, prefix, 1) <= 1) return true
    }
    return false
}

/**
 * 0 exact, 1 prefix, 2 a word starts with it, 3 contains,
 * 4 every query word matches (prefix/fuzzy) or all significant title words are in the query,
 * 5 other.
 *
 * Punctuation and diacritics are normalized so "Desprotegida, el crimen de Pazos" matches
 * "Desprotegida: El crimen de Pazos" as rank 0.
 */
internal fun smartTitleMatchRank(title: String, query: String): Int {
    val queryClean = cleanSearchText(query)
    if (queryClean.isEmpty()) return 5
    val titleClean = cleanSearchText(title)
    if (titleClean.isEmpty()) return 5

    val withoutArticle = titleClean.replaceFirst(SMART_LEADING_ARTICLE, "")
    val queryWithoutArticle = queryClean.replaceFirst(SMART_LEADING_ARTICLE, "")

    if (titleClean == queryClean || withoutArticle == queryClean ||
        (queryWithoutArticle.isNotEmpty() && withoutArticle == queryWithoutArticle)
    ) return 0

    if (titleClean.startsWith(queryClean) || withoutArticle.startsWith(queryClean)) return 1

    val titleWords = titleClean.split(' ').filter { it.isNotEmpty() }
    val queryWords = queryClean.split(' ').filter { it.isNotEmpty() }

    if (queryWords.size == 1 && titleWords.any { it.startsWith(queryClean) }) return 2
    if (titleClean.contains(queryClean)) return 3

    // All query words match a title word (exact, prefix, or mild typo).
    if (queryWords.size > 1 && queryWords.all { q -> titleWords.any { tokenMatchesFuzzy(q, it) } }) return 4

    // Single-word typo match (e.g. "Desprotejida" -> "Desprotegida").
    if (queryWords.size == 1 && titleWords.any { tokenMatchesFuzzy(queryClean, it) }) return 4

    // Subtitle/extra-word tolerance: e.g. user searched "Desprotegida, el crimen de Pazos"
    // and the catalog entry is titled "El crimen de Pazos" (every significant word of the title
    // appears in the user's query, and at least 2 significant words match).
    val sigTitle = significantTokens(titleClean)
    val sigQuery = significantTokens(queryClean)
    if (sigTitle.size >= 2 && sigQuery.size >= 2) {
        val matchedTitleWords = sigTitle.count { tw -> sigQuery.any { qw -> tokenMatchesFuzzy(qw, tw) } }
        if (matchedTitleWords == sigTitle.size) return 4
        val matchedQueryWords = sigQuery.count { qw -> sigTitle.any { tw -> tokenMatchesFuzzy(qw, tw) } }
        if (matchedQueryWords * 2 >= sigQuery.size && matchedQueryWords >= 2) return 4
    }

    return 5
}

/**
 * Secondary tie-breaker within the same [smartTitleMatchRank]: lower is better.
 * Rewards higher fraction of matched query words so partial-subtitle hits beat unrelated hits.
 */
internal fun smartTitleCoveragePenalty(title: String, query: String): Int {
    val queryWords = tokenizeSearchText(query)
    if (queryWords.isEmpty()) return 0
    val titleWords = tokenizeSearchText(title)
    if (titleWords.isEmpty()) return 100
    val matched = queryWords.count { q -> titleWords.any { tokenMatchesFuzzy(q, it) } }
    return ((queryWords.size - matched) * 100) / queryWords.size
}
