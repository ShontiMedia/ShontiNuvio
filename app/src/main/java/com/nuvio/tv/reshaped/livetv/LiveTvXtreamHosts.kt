package com.nuvio.tv.reshaped.livetv

import android.util.Log
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * The backup servers of an Xtream login: other addresses of the same provider, asked when the main
 * one does not answer. Channel links, favourites and hidden channels always name the main server;
 * only the request (or the link given to the player) goes to another one, so nothing has to be
 * loaded or saved again when a server goes down or comes back.
 *
 * The server that answered last is asked first until the app is closed. A login is only ever sent
 * to the addresses the viewer entered for it, and logins without backup servers are left alone.
 */
internal object LiveTvXtreamHosts {
    private const val TAG = "LiveTvXtreamHosts"
    private const val MAX_BACKUPS = 5
    /** A server that is down is left sooner than the client's own wait for a connection. */
    private const val CONNECT_TIMEOUT_S = 5
    /** How long a server that answered is taken to still be up, so changing channels does not ask it every time. */
    private const val CHECKED_FOR_MS = 5 * 60_000L

    /** The login being added or loaded: it is in use before its source is saved. */
    private val loading = ConcurrentHashMap<String, LiveTvXtreamSettings>()
    /** The server that answered last, by login. */
    private val preferred = ConcurrentHashMap<String, String>()
    private val checkedAt = ConcurrentHashMap<String, Long>()

    /** The saved logins; replaced in tests. */
    internal var saved: () -> List<LiveTvXtreamSettings> = {
        LiveTvRepository.uiState.value.sources.mapNotNull { source -> source.xtream.takeIf { source.type == LiveTvSourceType.Xtream } }
    }

    /** Server addresses typed with commas, spaces or line breaks between them; without `http://` it is added. */
    fun parse(text: String, primary: String = ""): List<String> =
        text.split(',', ';', ' ', '\n', '\r', '\t')
            .map(::xtreamServerAddress)
            .filter(String::isNotEmpty)
            .map { if (it.isHttpUrl()) it else "http://$it" }
            .filterNot { it.equals(primary, ignoreCase = true) }
            .distinctBy(String::lowercase)
            .take(MAX_BACKUPS)

    /** Called before [settings]'s channels are loaded. */
    fun loading(settings: LiveTvXtreamSettings) {
        loading[keyOf(settings)] = settings
        checkedAt.remove(keyOf(settings))
    }

    /** Whether [link] is a link of a login that has backup servers, on any of its servers. */
    fun hasBackups(link: String): Boolean = loginOf(link) != null

    /**
     * [link] on the server of its login to use now. The server used last is asked again after a few
     * minutes, or at once with [recheck]; when none answers, [link] on the server used so far.
     */
    suspend fun workingLink(link: String, recheck: Boolean = false): String {
        val login = loginOf(link) ?: return link
        val key = keyOf(login)
        val fresh = !recheck && checkedAt[key]?.let { System.currentTimeMillis() - it in 0 until CHECKED_FOR_MS } == true
        if (!fresh) {
            try {
                // Through the client's interceptor, which goes to the next server and remembers the one that answered.
                LiveTvHttp.stream(
                    "${login.serverUrl}/player_api.php?username=${login.username.urlEncoded()}&password=${login.password.urlEncoded()}",
                    LIVE_TV_PLAYLIST_HEADERS,
                    CHECK_READ_TIMEOUT_S,
                ) { it.read() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "No server of the login answered: ${error.javaClass.simpleName}")
            }
        }
        return moved(link, login, preferred[key] ?: login.serverUrl)
    }

    private const val CHECK_READ_TIMEOUT_S = 8L

    /** Sends a login's requests to the next server when one can't be reached or fails (HTTP 5xx). */
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val login = loginOf(request.url)
        if (login == null) chain.proceed(request) else proceed(chain, login)
    }

    private fun proceed(chain: Interceptor.Chain, login: LiveTvXtreamSettings): Response {
        val request = chain.request()
        val key = keyOf(login)
        val asked = servers(login)
        val quick = chain.withConnectTimeout(minOf(CONNECT_TIMEOUT_S * 1000, chain.connectTimeoutMillis().takeIf { it > 0 } ?: Int.MAX_VALUE), TimeUnit.MILLISECONDS)
        var failure: IOException? = null
        asked.forEachIndexed { index, server ->
            val url = moved(request.url.toString(), login, server).toHttpUrlOrNull() ?: return@forEachIndexed
            val response = try {
                quick.proceed(request.newBuilder().url(url).build())
            } catch (error: IOException) {
                // Stopped by the caller, not by the server.
                if (chain.call().isCanceled() || (error is InterruptedIOException && error !is SocketTimeoutException)) throw error
                failure = error
                return@forEachIndexed
            }
            if (response.code >= 500 && index < asked.lastIndex) {
                failure = IOException("HTTP ${response.code}")
                response.close()
                return@forEachIndexed
            }
            if (response.code < 500) {
                if (preferred.put(key, server) != server && index > 0) Log.i(TAG, "Using server ${index + 1} of the login")
                checkedAt[key] = System.currentTimeMillis()
            }
            return response
        }
        throw failure ?: IOException("No server answered")
    }

    /** The servers of [login] in the order to ask them: the one that answered last first. */
    private fun servers(login: LiveTvXtreamSettings): List<String> {
        val all = listOf(login.serverUrl) + login.backupServers
        val first = preferred[keyOf(login)]?.takeIf { it in all } ?: return all
        return listOf(first) + (all - first)
    }

    private fun keyOf(login: LiveTvXtreamSettings): String = "${login.serverUrl}\u0000${login.username}"

    /** The logins with backup servers; the one being loaded stands for its saved copy. */
    private fun logins(): List<LiveTvXtreamSettings> {
        val saved = saved()
        if (loading.isEmpty() && saved.none { it.backupServers.isNotEmpty() }) return emptyList()
        val byKey = LinkedHashMap<String, LiveTvXtreamSettings>()
        saved.forEach { byKey[keyOf(it)] = it }
        byKey.putAll(loading)
        return byKey.values.filter { it.backupServers.isNotEmpty() }
    }

    private fun loginOf(link: String): LiveTvXtreamSettings? {
        val logins = logins()
        if (logins.isEmpty()) return null
        val url = link.toHttpUrlOrNull() ?: return null
        return logins.firstOrNull { url.isOf(it) }
    }

    private fun loginOf(url: HttpUrl): LiveTvXtreamSettings? = logins().firstOrNull { url.isOf(it) }

    /** Whether this is one of [login]'s own links, on any of its servers: its API, its guide or a stream. */
    private fun HttpUrl.isOf(login: LiveTvXtreamSettings): Boolean {
        val rest = (listOf(login.serverUrl) + login.backupServers).firstNotNullOfOrNull { pathAfter(it) } ?: return false
        return when (rest.firstOrNull()) {
            "player_api.php", "xmltv.php", "get.php" ->
                queryParameter("username") == login.username && queryParameter("password") == login.password
            "live", "movie", "series", "timeshift" -> rest.getOrNull(1) == login.username && rest.getOrNull(2) == login.password
            else -> false
        }
    }

    /** The path below [server], or null when this is not on it. */
    private fun HttpUrl.pathAfter(server: String): List<String>? {
        val base = server.toHttpUrlOrNull() ?: return null
        if (base.scheme != scheme || base.host != host || base.port != port) return null
        val folder = base.pathSegments.filter(String::isNotEmpty)
        return pathSegments.takeIf { it.size > folder.size && it.subList(0, folder.size) == folder }?.drop(folder.size)
    }

    /** [link] on [server] instead of the login's server it names; everything after the address stays as written. */
    private fun moved(link: String, login: LiveTvXtreamSettings, server: String): String {
        val url = link.toHttpUrlOrNull() ?: return link
        val from = (listOf(login.serverUrl) + login.backupServers).firstOrNull { url.pathAfter(it) != null } ?: return link
        if (from == server) return link
        val folderParts = from.toHttpUrlOrNull()?.pathSegments?.count(String::isNotEmpty) ?: 0
        // The path starts at the first "/" after "scheme://host"; the server's own folders are skipped.
        var at = link.indexOf('/', link.indexOf("://") + 3)
        repeat(folderParts) { at = link.indexOf('/', at + 1) }
        return if (at < 0) link else server + link.substring(at)
    }

    /** Forgets everything learned; for tests. */
    internal fun reset() {
        loading.clear()
        preferred.clear()
        checkedAt.clear()
    }
}
