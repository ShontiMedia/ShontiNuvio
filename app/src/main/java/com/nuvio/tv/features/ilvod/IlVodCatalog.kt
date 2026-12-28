package com.nuvio.tv.features.ilvod

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Show lists and episode lists of all channels, cached (shows also on disk so a cold start is quick). */
class IlVodCatalog(http: IlVodHttp, private val cacheDir: File?) {
    val providers: List<IlVodProvider> = listOf(
        KeshetVod(http),
        ReshetVod(http),
        KanVod.kan11(http),
        KanVod.kanKids(http),
        UnivtecVod.channel14(http)
    )

    private class Timed<T>(val at: Long, val value: T)

    private val shows = ConcurrentHashMap<String, Timed<List<IlVodShow>>>()
    private val episodes = ConcurrentHashMap<String, Timed<List<IlVodEpisode>>>()
    private val pool = Executors.newFixedThreadPool(providers.size) { r -> Thread(r, "ilvod").apply { isDaemon = true } }

    fun provider(id: String): IlVodProvider? = providers.firstOrNull { it.id == id }

    fun shows(providerId: String): List<IlVodShow> {
        val provider = provider(providerId) ?: return emptyList()
        val now = System.currentTimeMillis()
        shows[providerId]?.takeIf { now - it.at < SHOWS_TTL_MS }?.let { return it.value }
        synchronized(lockFor(providerId)) {
            shows[providerId]?.takeIf { now - it.at < SHOWS_TTL_MS }?.let { return it.value }
            val fresh = runCatching { provider.shows() }.getOrElse { IlVodLog.w("shows $providerId", it); emptyList() }
            if (fresh.isNotEmpty()) {
                shows[providerId] = Timed(now, fresh)
                writeDisk(providerId, fresh)
                return fresh
            }
            // Site did not answer: keep the last list we had (memory, then disk) for a short while.
            val stale = shows[providerId]?.value ?: readDisk(providerId)
            shows[providerId] = Timed(now - SHOWS_TTL_MS + RETRY_MS, stale)
            return stale
        }
    }

    private val genrePages = ConcurrentHashMap<String, Timed<List<IlVodShow>>>()

    fun shows(providerId: String, genre: IlVodGenre): List<IlVodShow> {
        val pageId = genre.pageId ?: return shows(providerId).filter { show -> show.genres.any { it in genre.tags } }
        val provider = provider(providerId) ?: return emptyList()
        val cacheKey = "genre:$providerId:${genre.id}"
        val now = System.currentTimeMillis()
        genrePages[cacheKey]?.takeIf { now - it.at < SHOWS_TTL_MS }?.let { return it.value }
        synchronized(lockFor(cacheKey)) {
            genrePages[cacheKey]?.takeIf { now - it.at < SHOWS_TTL_MS }?.let { return it.value }
            val fresh = runCatching { provider.genrePage(pageId) }.getOrElse { IlVodLog.w("genre $cacheKey", it); emptyList() }
            // Site did not answer: the last list stays, and it is asked again shortly.
            val value = fresh.ifEmpty { genrePages[cacheKey]?.value.orEmpty() }
            genrePages[cacheKey] = Timed(if (fresh.isEmpty()) now - SHOWS_TTL_MS + RETRY_MS else now, value)
            return value
        }
    }

    /** All channels at once (in parallel), for title matching. */
    fun allShows(): List<IlVodShow> =
        providers.map { p -> pool.submit<List<IlVodShow>> { shows(p.id) } }
            .flatMap { runCatching { it.get(40, TimeUnit.SECONDS) }.getOrDefault(emptyList()) }

    fun show(providerId: String, key: String): IlVodShow? =
        shows(providerId).firstOrNull { it.key == key }
            ?: provider(providerId)?.let { IlVodShow(providerId, key, "") }

    fun episodes(show: IlVodShow): List<IlVodEpisode> {
        val cacheKey = "${show.provider}:${show.key}"
        val now = System.currentTimeMillis()
        episodes[cacheKey]?.takeIf { now - it.at < EPISODES_TTL_MS }?.let { return it.value }
        synchronized(lockFor(cacheKey)) {
            episodes[cacheKey]?.takeIf { now - it.at < EPISODES_TTL_MS }?.let { return it.value }
            val provider = provider(show.provider) ?: return emptyList()
            val fresh = runCatching { provider.episodes(show) }.getOrElse { IlVodLog.w("episodes $cacheKey", it); emptyList() }
            if (episodes.size > 200) episodes.clear()
            episodes[cacheKey] = Timed(if (fresh.isEmpty()) now - EPISODES_TTL_MS + RETRY_MS else now, fresh)
            return fresh
        }
    }

    /** Shows on any channel whose name is the same as one of [names] (Hebrew spelling differences ignored). */
    fun match(names: Collection<String>): List<IlVodShow> {
        val wanted = names.map(::normalize).filter { it.length >= 2 }.toSet()
        if (wanted.isEmpty()) return emptyList()
        return allShows().filter { normalize(it.title) in wanted }
    }

    private val locks = ConcurrentHashMap<String, Any>()
    private fun lockFor(key: String): Any = locks.getOrPut(key) { Any() }

    private fun diskFile(providerId: String): File? = cacheDir?.let { File(it, "ilvod_shows_$providerId.json") }

    private fun writeDisk(providerId: String, list: List<IlVodShow>) {
        val file = diskFile(providerId) ?: return
        runCatching {
            val array = JSONArray()
            list.forEach { s ->
                array.put(
                    JSONObject()
                        .put("key", s.key).put("title", s.title).put("description", s.description)
                        .put("poster", s.poster ?: "").put("background", s.background ?: "")
                        .put("genres", JSONArray(s.genres))
                )
            }
            file.parentFile?.mkdirs()
            file.writeText(array.toString())
        }
    }

    private fun readDisk(providerId: String): List<IlVodShow> {
        val file = diskFile(providerId)?.takeIf { it.isFile } ?: return emptyList()
        return runCatching {
            JSONArray(file.readText()).objects().mapNotNull { o ->
                IlVodShow(
                    provider = providerId,
                    key = o.str("key") ?: return@mapNotNull null,
                    title = o.str("title") ?: return@mapNotNull null,
                    description = o.str("description").orEmpty(),
                    poster = o.str("poster"),
                    background = o.str("background"),
                    genres = o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val SHOWS_TTL_MS = 6 * 60 * 60 * 1000L
        private const val EPISODES_TTL_MS = 60 * 60 * 1000L
        private const val RETRY_MS = 5 * 60 * 1000L

        private val NIQQUD = Regex("[\u0591-\u05C7]")
        private val YEAR = Regex("""\(\s*(19|20)\d{2}\s*\)""")
        private val QUOTES = Regex("""["'׳״`’‘“”]""")
        private val PUNCT = Regex("""[\-–—:,.!?()\[\]|/\\]+""")
        private val SPACES = Regex("""\s+""")

        fun normalize(name: String): String = name
            .replace(NIQQUD, "")
            .replace(YEAR, " ")
            .replace(QUOTES, "")
            .replace(PUNCT, " ")
            .replace(SPACES, " ")
            .trim()
            .lowercase()
    }
}
