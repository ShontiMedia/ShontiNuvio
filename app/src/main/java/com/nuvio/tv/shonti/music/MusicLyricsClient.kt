package com.nuvio.tv.shonti.music

import android.content.Context
import com.nuvio.tv.ui.screens.player.ShontiLiveSubs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * The lyrics window's network side. The words come from LRCLIB (free, no key), straight to the device. A translation
 * goes through our site, which runs it on the viewer's OWN linked Gemini key only (`/api/public/music-lyrics`).
 */
internal object MusicLyricsClient {
    sealed interface Found {
        data class Lyrics(val lyrics: SongLyrics) : Found
        data object None : Found
        data object Failed : Found
    }

    sealed interface Translated {
        /** Each line's words -> its translation. */
        data class Lines(val byText: Map<String, String>) : Translated
        data object SameLanguage : Translated
        data object NoKey : Translated
        data object KeyInvalid : Translated
        data object Quota : Translated
        data object Failed : Translated
    }

    /** Language code -> its own name; the site knows the same list. */
    val LANGUAGES = listOf(
        "he" to "עברית", "en" to "English", "ar" to "العربية", "ru" to "Русский", "uk" to "Українська",
        "fr" to "Français", "es" to "Español", "am" to "አማርኛ", "de" to "Deutsch", "it" to "Italiano",
        "pt" to "Português", "ro" to "Română", "pl" to "Polski", "tr" to "Türkçe",
    )

    private const val LRCLIB = "https://lrclib.net/api"
    private const val TRANSLATE_URL = "https://shonti-nuvio.dev/api/public/music-lyrics"
    private const val KEY_LANGUAGE = "music_lyrics_language"
    private const val KEEP = 40
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // Used from the main thread only.
    private val lyricsBySong = LinkedHashMap<String, Found>()
    private val translations = LinkedHashMap<String, Translated.Lines>()

    /** The language the viewer last chose, or null for no translation. */
    var language: String?
        get() = readSetting(KEY_LANGUAGE)?.takeIf { code -> LANGUAGES.any { it.first == code } }
        set(value) = writeSetting(KEY_LANGUAGE, value.orEmpty())

    suspend fun find(track: MusicTrack): Found {
        val song = "${track.addonBase}/${track.id}"
        lyricsBySong[song]?.let { return it }
        val found = try {
            search(track)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            Found.Failed
        }
        if (found != Found.Failed) lyricsBySong.keep(song, found)
        return found
    }

    private suspend fun search(track: MusicTrack): Found {
        val title = "track_name" to track.title
        val artist = "artist_name" to track.artist
        if (track.durationSec > 0) {
            val exact = lrclib("get", title, artist, "album_name" to track.album.orEmpty(), "duration" to track.durationSec.toString())
            (exact as? JsonObject)?.let { MusicLyrics.read(record(it)) }?.let { return Found.Lyrics(it) }
        }
        val short = MusicSongMatch.titleWords(track.title).joinToString(" ")
        val by = MusicSongMatch.artistWords(track.artist).joinToString(" ")
        val asked = listOf(
            listOf("track_name" to short, "artist_name" to by),
            // The artist may be written in another alphabet there.
            listOf("track_name" to short),
        )
        for (query in asked) {
            val answers = (lrclib("search", *query.toTypedArray()) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val best = MusicLyrics.pick(answers.map(::record), track.title, track.artist, track.durationSec) ?: continue
            MusicLyrics.read(best)?.let { return Found.Lyrics(it) }
        }
        return Found.None
    }

    private fun record(o: JsonObject) = LyricsRecord(
        title = o.text("trackName").orEmpty(),
        artist = o.text("artistName").orEmpty(),
        durationSec = o.text("duration")?.toDoubleOrNull() ?: 0.0,
        timed = o.text("syncedLyrics"),
        plain = o.text("plainLyrics"),
    )

    /** Null: it has no such song. */
    private suspend fun lrclib(call: String, vararg query: Pair<String, String>): JsonElement? {
        val url = "$LRCLIB/$call?" + query.filter { it.second.isNotBlank() }.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        val (status, body) = httpGet(url)
        if (status == 404) return null
        if (status !in 200..299) throw MusicAddonException("Lyrics: HTTP $status")
        return json.parseToJsonElement(body)
    }

    suspend fun translate(track: MusicTrack, lyrics: SongLyrics, lang: String): Translated {
        if (lang == "he" && MusicLyrics.isHebrewSong(lyrics.lines)) return Translated.SameLanguage
        val song = "$lang/${track.addonBase}/${track.id}"
        translations[song]?.let { return it }
        val token = viewerToken() ?: return Translated.NoKey
        val lines = MusicLyrics.toTranslate(lyrics.lines)
        val ask = buildJsonObject {
            put("token", token)
            put("lang", lang)
            put("title", track.title)
            put("artist", track.artist)
            put("lines", JsonArray(lines.map(::JsonPrimitive)))
        }.toString()
        repeat(2) { attempt ->
            val answer = try {
                json.parseToJsonElement(httpPost(TRANSLATE_URL, ask)) as? JsonObject
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: return Translated.Failed
            when (answer.text("status")) {
                "ok" -> {
                    val given = (answer["lines"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                    if (given.size != lines.size) return Translated.Failed
                    // A line that came back as it was needs no second copy under it.
                    val byText = lines.zip(given).filter { (own, other) -> other.isNotBlank() && !other.equals(own, ignoreCase = true) }.toMap()
                    if (byText.isEmpty()) return Translated.SameLanguage
                    return Translated.Lines(byText).also { translations.keep(song, it) }
                }
                "busy" -> if (attempt == 0) delay((answer.text("retryMs")?.toLongOrNull() ?: 5_000L).coerceIn(1_000L, 20_000L))
                else -> return when (answer.text("reason")) {
                    "no key" -> Translated.NoKey
                    "key invalid" -> Translated.KeyInvalid
                    "quota" -> Translated.Quota
                    else -> Translated.Failed
                }
            }
        }
        return Translated.Quota
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun <T> LinkedHashMap<String, T>.keep(key: String, value: T) {
        put(key, value)
        if (size > KEEP) remove(keys.first())
    }

    // ---- this app's network and settings ----

    @Volatile private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    private val http by lazy {
        // A long song takes the translation up to 40 seconds.
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(50, TimeUnit.SECONDS).build()
    }

    private fun prefs() = appContext?.getSharedPreferences("shonti_music", Context.MODE_PRIVATE)

    private fun readSetting(key: String): String? = prefs()?.getString(key, null)

    private fun writeSetting(key: String, value: String) {
        prefs()?.edit()?.putString(key, value)?.apply()
    }

    private fun viewerToken(): String? = appContext?.let(ShontiLiveSubs::token)

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    private suspend fun httpGet(url: String): Pair<Int, String> = send(Request.Builder().url(url).build())

    private suspend fun httpPost(url: String, body: String): String =
        send(Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build()).second

    private suspend fun send(request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
    }
}
