package com.nuvio.tv.ui.screens.search

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbMultiSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * ShontiNuvio: "did you mean" for a search that found nothing. Add-on catalogs match titles
 * literally, so one wrong letter ("brekaing bad", "הבורחת") ends in No Results. This asks TMDB for
 * titles near the query (the query itself, then the first letters of its words, which a typo later
 * in the word does not touch) and returns the closest title when it is only a typo or two away.
 * Distance and matching rules come from Notflix's smart search (NotflixSmartSearch.kt).
 */
internal object ShontiSearchSpell {
    private const val TAG = "ShontiSearchSpell"
    private const val LOOKUP_TIMEOUT_MS = 4_000L
    private val HEBREW = Regex("[\\u0590-\\u05FF]")

    suspend fun correct(tmdbApi: TmdbApi, rawQuery: String): String? {
        val query = rawQuery.trim()
        val queryClean = cleanSearchText(query)
        if (queryClean.length < 3) return null
        val hebrew = HEBREW.containsMatchIn(query)

        // Latin queries: IMDb's suggestion service is typo-tolerant and needs no key ("breking bed" ->
        // Breaking Bad), while TMDB search is literal. Take the first title in IMDb's own order (popular
        // first) that is close enough, so a little-known near title ("Breaking Bed") doesn't win.
        if (!hebrew) {
            imdbSuggestions(queryClean)
                ?.firstOrNull { distanceTo(queryClean, it) != null }
                ?.let { return it.trim() }
        }

        val apiKey = BuildConfig.TMDB_API_KEY.trim()
        if (apiKey.isEmpty()) return null
        val language = if (hebrew) "he-IL" else "en-US"

        val lookups = LinkedHashSet<String>()
        lookups += query
        val tokens = tokenizeSearchText(query)
        // The query without each of its words: a typo sits in one word, so one of these is clean
        // ("תעתוע של סיפור" finds "צעצוע של סיפור" through "של סיפור").
        if (tokens.size >= 2) {
            for (skip in tokens.indices.sortedByDescending { tokens[it].length }) {
                val rest = tokens.filterIndexed { index, _ -> index != skip }.joinToString(" ")
                if (rest.length >= 3) lookups += rest
            }
        }
        tokens.firstOrNull()?.let { lookups += prefixOf(it) }
        tokens.maxByOrNull { it.length }?.let { lookups += prefixOf(it) }

        var best: Pair<String, Int>? = null
        var bestPopularity = -1.0
        for (lookup in lookups.take(6)) {
            if (lookup.length < 2) continue
            val results = fetch(tmdbApi, apiKey, lookup, language) ?: continue
            for (result in results) {
                val popularity = result.popularity ?: 0.0
                val names = listOfNotNull(result.title, result.name, result.originalTitle, result.originalName)
                for (name in names) {
                    val distance = distanceTo(queryClean, name) ?: continue
                    val current = best
                    if (current == null || distance < current.second ||
                        (distance == current.second && popularity > bestPopularity)
                    ) {
                        best = name to distance
                        bestPopularity = popularity
                    }
                }
            }
            // A near title is found; save the remaining lookups.
            if ((best?.second ?: Int.MAX_VALUE) <= 2) break
        }
        return best?.first?.trim()?.takeIf { cleanSearchText(it) != queryClean }
    }

    /** Typo distance between the query and [title], or null when they are not a near match. */
    private fun distanceTo(queryClean: String, title: String): Int? {
        val titleClean = cleanSearchText(title)
        if (titleClean.isEmpty() || titleClean == queryClean) return null
        val maxDistance = maxDistanceFor(queryClean.length)
        val distance = boundedEditDistance(queryClean, titleClean, maxDistance)
        if (distance <= maxDistance) return distance
        // A typo in each word of a longer title still counts when every word matches.
        if (smartTitleMatchRank(title, queryClean) <= 4 &&
            tokenizeSearchText(queryClean).size == tokenizeSearchText(titleClean).size
        ) return maxDistance
        return null
    }

    private fun maxDistanceFor(length: Int): Int = when {
        length >= 12 -> 3
        length >= 7 -> 2
        else -> 1
    }

    private val IMDB_TITLE_KINDS = setOf("movie", "tvSeries", "tvMiniSeries", "tvMovie", "tvSpecial", "short", "tvShort")

    /** Title names from IMDb's public suggestion endpoint, in its order; null when it can't be reached. */
    private suspend fun imdbSuggestions(queryClean: String): List<String>? = try {
        withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                val path = queryClean.replace(' ', '_').take(60)
                val first = URLEncoder.encode(path.take(1), "UTF-8")
                val url = URL("https://v3.sg.media-imdb.com/suggestion/$first/${URLEncoder.encode(path, "UTF-8")}.json")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = LOOKUP_TIMEOUT_MS.toInt()
                    readTimeout = LOOKUP_TIMEOUT_MS.toInt()
                }
                try {
                    if (connection.responseCode !in 200..299) return@withContext null
                    val items = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                        .optJSONArray("d") ?: return@withContext emptyList<String>()
                    (0 until items.length()).mapNotNull { index ->
                        val item = items.optJSONObject(index) ?: return@mapNotNull null
                        item.optString("l").takeIf { it.isNotBlank() && item.optString("qid") in IMDB_TITLE_KINDS }
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "IMDb lookup failed: ${e.message}")
        null
    }

    /** The first letters of a word, which a typo later in the word leaves intact. */
    private fun prefixOf(token: String): String = if (token.length >= 4) token.take(3) else token

    private suspend fun fetch(
        tmdbApi: TmdbApi,
        apiKey: String,
        query: String,
        language: String
    ): List<TmdbMultiSearchResult>? = try {
        withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            tmdbApi.searchMulti(apiKey, query, language).body()?.results
                ?.filter { it.mediaType == "movie" || it.mediaType == "tv" }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "TMDB lookup failed: ${e.message}")
        null
    }
}
