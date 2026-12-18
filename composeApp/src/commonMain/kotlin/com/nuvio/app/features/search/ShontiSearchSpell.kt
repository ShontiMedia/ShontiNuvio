package com.nuvio.app.features.search

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * ShontiNuvio: "did you mean" for a search that found nothing. Add-on catalogs match titles literally, so one wrong
 * letter ("brekaing bad") ends in No results. This asks TMDB for titles near the query (the query itself, then the
 * first letters of its words, which a typo later in the word does not touch) and returns the closest title when it is
 * only a typo or two away. Distance rules from Notflix's smart search (DaoeZ/notflix, GPL-3.0).
 */
internal object ShontiSearchSpell {
    private const val LOOKUP_TIMEOUT_MS = 4_000L
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class MultiSearch(val results: List<Hit>? = null)

    @Serializable
    private data class Hit(
        @SerialName("media_type") val mediaType: String? = null,
        val title: String? = null,
        val name: String? = null,
        @SerialName("original_title") val originalTitle: String? = null,
        @SerialName("original_name") val originalName: String? = null,
        val popularity: Double? = null,
    )

    suspend fun correct(rawQuery: String): String? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey().trim()
        if (apiKey.isEmpty()) return null
        val query = rawQuery.trim()
        val queryClean = clean(query)
        if (queryClean.length < 3) return null
        val language = if (query.any { it in '\u0590'..'\u05FF' }) "he-IL" else "en-US"

        val lookups = LinkedHashSet<String>()
        lookups += query
        val words = queryClean.split(' ').filter { it.isNotEmpty() }
        words.firstOrNull()?.let { lookups += prefixOf(it) }
        words.maxByOrNull { it.length }?.let { lookups += prefixOf(it) }

        var best: String? = null
        var bestDistance = Int.MAX_VALUE
        var bestPopularity = -1.0
        val maxDistance = when {
            queryClean.length >= 12 -> 3
            queryClean.length >= 7 -> 2
            else -> 1
        }
        for (lookup in lookups.take(3)) {
            if (lookup.length < 2) continue
            val hits = fetch(apiKey, lookup, language) ?: continue
            for (hit in hits) {
                val popularity = hit.popularity ?: 0.0
                for (name in listOfNotNull(hit.title, hit.name, hit.originalTitle, hit.originalName)) {
                    val nameClean = clean(name)
                    if (nameClean.isEmpty() || nameClean == queryClean) continue
                    val distance = editDistance(queryClean, nameClean, maxDistance)
                    if (distance > maxDistance) continue
                    if (distance < bestDistance || (distance == bestDistance && popularity > bestPopularity)) {
                        best = name.trim()
                        bestDistance = distance
                        bestPopularity = popularity
                    }
                }
            }
            if (bestDistance == 1) break
        }
        return best
    }

    private fun prefixOf(word: String): String = if (word.length >= 4) word.take(3) else word

    private suspend fun fetch(apiKey: String, query: String, language: String): List<Hit>? = try {
        withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            val url = buildTmdbUrl(
                "search/multi",
                apiKey,
                mapOf("query" to query, "language" to language, "include_adult" to "false"),
            )
            json.decodeFromString<MultiSearch>(httpGetText(url)).results
                ?.filter { it.mediaType == "movie" || it.mediaType == "tv" }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Lower case, no accents marks or niqqud, punctuation as single spaces. */
    internal fun clean(text: String): String = buildString {
        var space = false
        for (c in text.lowercase()) {
            when {
                c.category == CharCategory.NON_SPACING_MARK || c == '"' || c == '\'' || c == '״' || c == '׳' -> Unit
                c.isLetterOrDigit() -> {
                    if (space && isNotEmpty()) append(' ')
                    space = false
                    append(c)
                }
                else -> space = true
            }
        }
    }

    /** Damerau-Levenshtein distance, or [max] + 1 as soon as it is past [max]. */
    internal fun editDistance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        var prevPrev = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prevPrev[j - 2] + 1)
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return max + 1
            val t = prevPrev
            prevPrev = prev
            prev = curr
            curr = t
        }
        return prev[b.length]
    }
}
