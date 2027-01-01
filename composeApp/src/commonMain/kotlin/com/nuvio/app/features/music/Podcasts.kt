package com.nuvio.app.features.music

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import com.nuvio.app.shonti.heEn
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The [MusicTrack.addonBase] of podcast episodes: they use the music player, and nothing else of the music. */
internal const val PODCASTS = "shonti:podcasts"

internal val MusicTrack.isPodcast: Boolean get() = addonBase == PODCASTS

@Serializable
data class PodcastShow(
    /** Apple's number for it. */
    val id: String,
    val title: String,
    val author: String = "",
    val artworkUrl: String? = null,
    /** Missing in the charts: asked for when the show is opened. */
    val feedUrl: String? = null,
)

/** An episode that was started: where it stopped, or that it was heard to its end. */
@Serializable
data class PodcastHeard(
    val track: MusicTrack,
    val positionMs: Long,
    val durationMs: Long = 0,
    val done: Boolean = false,
)

/**
 * Which podcasts there are: Apple's public directory, with no key and no sign-in. A show's episodes come from its own
 * feed, and the sound from its own host. All asked from the device: Apple answers only so many questions a minute
 * from one address, so a server asking for everyone would soon be refused.
 */
internal object PodcastDirectory {
    private const val LOOKUP = "https://itunes.apple.com"
    private const val CHARTS = "https://rss.marketingtools.apple.com/api/v2"
    /** A long-running show's feed is 9 MB, mostly descriptions. Newest come first: this is hundreds of episodes. */
    private const val FEED_BYTES = 3 * 1024 * 1024
    private const val FEED_GOOD_FOR_MS = 10 * 60_000L
    private const val FEEDS_KEPT = 4
    private const val TRIES = 3
    private const val REFUSED_WAIT_MS = 2_000L
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class Feed(val show: String, val atMs: Long, val episodes: List<PodcastEpisode>)
    private var feeds: List<Feed> = emptyList()

    /** The most heard shows in [country] ("il", "us"). */
    suspend fun chart(country: String): List<PodcastShow> = parseChart(ask("$CHARTS/$country/podcasts/top/50/podcasts.json"))

    suspend fun search(query: String): List<PodcastShow> =
        parseShows(ask("$LOOKUP/search?media=podcast&country=IL&limit=40&term=${MusicPlatform.encode(query)}"))

    /** The show with its feed's address; null: the directory doesn't have it any more. */
    suspend fun show(id: String): PodcastShow? = parseShows(ask("$LOOKUP/lookup?country=IL&id=${MusicPlatform.encode(id)}")).firstOrNull()

    /** Newest first. Throws when the feed can't be read. */
    suspend fun episodes(show: PodcastShow, fresh: Boolean = false): List<PodcastEpisode> {
        val now = MusicPlatform.wallClockMs()
        if (!fresh) feeds.firstOrNull { it.show == show.id && now - it.atMs in 0 until FEED_GOOD_FOR_MS }?.let { return it.episodes }
        val address = show.feedUrl ?: show(show.id)?.feedUrl ?: throw MusicAddonException("No feed for ${show.title}")
        val (status, body) = MusicPlatform.get(address, maxBytes = FEED_BYTES)
        if (status !in 200..299) throw MusicAddonException("Feed $status")
        val episodes = withContext(Dispatchers.Default) { PodcastFeed.parse(body, show) }
        if (episodes.isNotEmpty()) feeds = (listOf(Feed(show.id, now, episodes)) + feeds.filter { it.show != show.id }).take(FEEDS_KEPT)
        return episodes
    }

    private suspend fun ask(url: String): String {
        var tries = 0
        while (true) {
            val (status, body) = MusicPlatform.get(url)
            if (status in 200..299) return body
            // Too many questions in a short time: Apple says 403.
            if (++tries >= TRIES || (status != 403 && status != 429)) throw MusicAddonException("Podcasts $status")
            delay(REFUSED_WAIT_MS * tries)
        }
    }

    fun parseChart(body: String): List<PodcastShow> {
        val feed = (json.parseToJsonElement(body) as? JsonObject)?.get("feed") as? JsonObject
        return feed?.objects("results").orEmpty().mapNotNull { o ->
            PodcastShow(
                id = o.text("id") ?: return@mapNotNull null,
                title = o.text("name") ?: return@mapNotNull null,
                author = o.text("artistName").orEmpty(),
                artworkUrl = o.text("artworkUrl100")?.replace("/100x100", "/600x600"),
            )
        }
    }

    fun parseShows(body: String): List<PodcastShow> =
        (json.parseToJsonElement(body) as? JsonObject)?.objects("results").orEmpty().mapNotNull { o ->
            PodcastShow(
                id = o.text("collectionId") ?: return@mapNotNull null,
                title = o.text("collectionName") ?: return@mapNotNull null,
                author = o.text("artistName").orEmpty(),
                artworkUrl = o.text("artworkUrl600") ?: o.text("artworkUrl100"),
                // A show that only plays in Apple's own app has none.
                feedUrl = o.text("feedUrl") ?: return@mapNotNull null,
            )
        }

    private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

/** The viewer's podcasts on this device: the shows they keep, and how far each episode was heard. */
internal object PodcastLibrary {
    private const val KEY_SHOWS = "podcast_shows"
    private const val KEY_HEARD = "podcast_heard"
    private const val KEY_SPEED = "podcast_speed"
    private const val MAX_HEARD = 150
    /** Stopped this close to the end counts as heard. */
    private const val NEAR_END_MS = 30_000L
    private const val BARELY_STARTED_MS = 5_000L
    /** Carrying on goes back a little, to get into it again. */
    private const val BACK_UP_MS = 3_000L
    val SPEEDS = listOf(0.8f, 1f, 1.2f, 1.5f, 1.75f, 2f)

    private val json = Json { ignoreUnknownKeys = true }
    private val showsFlow by lazy { MutableStateFlow(load(KEY_SHOWS, PodcastShow.serializer())) }
    private val heardFlow by lazy { MutableStateFlow(load(KEY_HEARD, PodcastHeard.serializer())) }
    private val speedFlow by lazy { MutableStateFlow(MusicPlatform.readSetting(KEY_SPEED)?.toFloatOrNull()?.takeIf { it in SPEEDS } ?: 1f) }

    val shows: StateFlow<List<PodcastShow>> get() = showsFlow
    /** Last heard first. */
    val heard: StateFlow<List<PodcastHeard>> get() = heardFlow
    val speed: StateFlow<Float> get() = speedFlow

    fun toggle(show: PodcastShow) {
        val now = showsFlow.value
        showsFlow.value = if (now.any { it.id == show.id }) now.filter { it.id != show.id } else listOf(show) + now
        save(KEY_SHOWS, PodcastShow.serializer(), showsFlow.value)
    }

    fun setSpeed(speed: Float) {
        speedFlow.value = speed
        MusicPlatform.writeSetting(KEY_SPEED, speed.toString())
    }

    fun noteProgress(track: MusicTrack, positionMs: Long, durationMs: Long) {
        if (positionMs < BARELY_STARTED_MS) return
        note(PodcastHeard(track, positionMs, durationMs, done = durationMs > 0 && durationMs - positionMs < NEAR_END_MS))
    }

    fun noteDone(track: MusicTrack, durationMs: Long) = note(PodcastHeard(track, 0, durationMs, done = true))

    private fun note(entry: PodcastHeard) {
        heardFlow.value = (listOf(entry) + heardFlow.value.filterNot { it.track.sameAs(entry.track) }).take(MAX_HEARD)
        save(KEY_HEARD, PodcastHeard.serializer(), heardFlow.value)
    }

    fun forget(track: MusicTrack) {
        heardFlow.value = heardFlow.value.filterNot { it.track.sameAs(track) }
        save(KEY_HEARD, PodcastHeard.serializer(), heardFlow.value)
    }

    /** Where to start [track]: from where it stopped, or from the beginning. */
    fun startMs(track: MusicTrack): Long {
        val last = heardFlow.value.firstOrNull { it.track.sameAs(track) } ?: return 0
        return if (last.done) 0 else (last.positionMs - BACK_UP_MS).coerceAtLeast(0)
    }

    private fun <T> load(key: String, serializer: KSerializer<T>): List<T> =
        MusicPlatform.readSetting(key)?.let { runCatching { json.decodeFromString(ListSerializer(serializer), it) }.getOrNull() }.orEmpty()

    private fun <T> save(key: String, serializer: KSerializer<T>, list: List<T>) =
        MusicPlatform.writeSetting(key, json.encodeToString(ListSerializer(serializer), list))
}

/**
 * Plays [episode]. The newer ones after it follow by themselves, in the order they came out; [all] is newest first.
 * Only some of them: a daily show has thousands.
 */
internal fun playEpisode(episode: MusicTrack, all: List<MusicTrack>) {
    val order = all.asReversed()
    val at = order.indexOfFirst { it.sameAs(episode) }
    if (at < 0) return MusicPlayer.playQueue(listOf(episode))
    val from = (at - 20).coerceAtLeast(0)
    MusicPlayer.playQueue(order.subList(from, (at + 50).coerceAtMost(order.size)).toList(), at - from)
}

/** The show an episode is from. Null: it can't be found (any more, or right now). */
internal suspend fun showOf(episode: MusicTrack): PodcastShow? {
    val id = episode.albumId ?: return null
    return PodcastLibrary.shows.value.firstOrNull { it.id == id } ?: try {
        PodcastDirectory.show(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }
}

/** "נשארו 12 דק'"; null: heard to the end, or its length isn't known. */
internal fun leftText(heard: PodcastHeard): String? {
    if (heard.done || heard.durationMs <= 0) return null
    val minutes = ((heard.durationMs - heard.positionMs) / 60_000).coerceAtLeast(1)
    return if (minutes == 1L) heEn("נשארה דקה", "1 min left") else heEn("נשארו $minutes דק'", "$minutes min left")
}

/** The day it came out, and its length or what is left of it. */
internal fun episodeLine(episode: PodcastEpisode, heard: PodcastHeard?): String = listOfNotNull(
    PodcastFeed.day(episode.publishedMs).ifEmpty { null },
    heard?.let(::leftText) ?: episode.track.durationSec.takeIf { it > 0 }?.let { heEn("${(it + 30) / 60} דק'", "${(it + 30) / 60} min") },
).joinToString(" · ")

/** "1.5×" */
internal fun speedText(speed: Float): String = speed.toString().removeSuffix(".0") + "×"
