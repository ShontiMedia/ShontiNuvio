package com.nuvio.app.features.trailer

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * ShontiNuvio: trailers straight from IMDb's own video CDN (signed MP4 / HLS), no YouTube.
 *
 * Fallback for when YouTube refuses this device (429 / bot check). IMDb's GraphQL host answers only
 * requests that look like its own website; other hosts or headers get a CloudFront 403.
 * Same as the TV app's ImdbTrailerClient. The links expire after about a day, so they are not stored.
 */
internal object ImdbTrailers {
    private const val API_URL = "https://graphql.prod.api.imdb.a2z.com/"
    private const val QUERY =
        "query(\$id: ID!){title(id:\$id){latestTrailer{id playbackURLs{videoDefinition videoMimeType url}}}}"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
    private val IMDB_ID = Regex("^tt\\d{5,10}$")
    private val DEFINITION_HEIGHT = mapOf("DEF_1080p" to 1080, "DEF_720p" to 720, "DEF_480p" to 480, "DEF_SD" to 272)

    private val client: HttpClient by lazy { createApiHttpClient() }
    private val json = Json { ignoreUnknownKeys = true }

    /** The latest IMDb trailer of the first valid IMDb id in [ids], or null. */
    suspend fun resolve(vararg ids: String?): TrailerPlaybackSource? {
        val id = ids.firstNotNullOfOrNull { it?.trim()?.takeIf(IMDB_ID::matches) } ?: return null
        return try {
            val body = buildJsonObject {
                put("query", QUERY)
                put("variables", buildJsonObject { put("id", id) })
            }.toString()
            val response = client.post(API_URL) {
                header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                header(HttpHeaders.AcceptLanguage, "en-US,en")
                header(HttpHeaders.Referrer, "https://www.imdb.com/")
                header(HttpHeaders.Origin, "https://www.imdb.com")
                header("x-imdb-client-name", "imdb-web-next-localized")
                setBody(TextContent(body, ContentType.Application.Json))
            }
            if (response.status.value !in 200..299) null else bestUrl(response.bodyAsText())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }?.let { TrailerPlaybackSource(videoUrl = it) }
    }

    /** Best MP4 in the answer, else the HLS playlist. */
    internal fun bestUrl(answer: String): String? {
        val root = json.parseToJsonElement(answer) as? JsonObject
        val title = (root?.get("data") as? JsonObject)?.get("title") as? JsonObject
        val urls = (title?.get("latestTrailer") as? JsonObject)?.get("playbackURLs") as? JsonArray ?: return null
        val items = urls.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val url = item.text("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            Triple(item.text("videoMimeType").orEmpty(), DEFINITION_HEIGHT[item.text("videoDefinition")] ?: 0, url)
        }
        return items.filter { it.first == "MP4" }.maxByOrNull { it.second }?.third
            ?: items.firstOrNull { it.first == "M3U8" }?.third
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
