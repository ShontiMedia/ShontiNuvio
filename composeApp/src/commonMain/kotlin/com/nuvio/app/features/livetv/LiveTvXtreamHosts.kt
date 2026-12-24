package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import io.ktor.http.encodeURLParameter
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** An Xtream server as typed, without the file or the last "/" some providers write after it. */
internal fun xtreamServerAddress(text: String): String =
    text.trim().trimEnd('/').substringBefore("/player_api.php").trimEnd('/')

/**
 * ShontiNuvio: the backup servers of the Xtream login, other addresses of the same provider asked
 * when the main one does not answer. Channel links and favourites always name the main server; only
 * the request (or the link given to the player) goes to another one, so nothing is loaded or saved
 * again when a server goes down or comes back.
 *
 * The server that answered last is asked first until the app is closed. The login is only ever sent
 * to the addresses entered for it, and a login without backup servers is left alone.
 */
internal object LiveTvXtreamHosts {
    private const val MAX_BACKUPS = 5
    private const val CHECK_TIMEOUT_MILLIS = 6_000L
    /** How long a server that answered is taken to still be up, so changing channels does not ask it every time. */
    private const val CHECKED_FOR_MILLIS = 5 * 60_000L

    /** The server in use and when it last answered; it belongs to one login ([key]). */
    private data class Answered(val key: String, val server: String, val atMillis: Long)

    private val answered = MutableStateFlow<Answered?>(null)

    /** The saved login and how a link is read; replaced in tests. */
    internal var savedLogin: () -> LiveTvXtreamSettings = { LiveTvRepository.uiState.value.xtreamSettings }
    internal var fetch: suspend (url: String, headers: Map<String, String>) -> String = { url, headers -> httpGetTextWithHeaders(url, headers) }

    /** Server addresses typed with commas, spaces or line breaks between them; without `http://` it is added. */
    fun parse(text: String, primary: String = ""): List<String> =
        text.split(',', ';', ' ', '\n', '\r', '\t')
            .map(::xtreamServerAddress)
            .filter(String::isNotEmpty)
            .map { if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it" }
            .filterNot { it.equals(primary, ignoreCase = true) }
            .distinctBy(String::lowercase)
            .take(MAX_BACKUPS)

    /** Whether [link] is a link of the login on any of its servers, and the login has backup servers. */
    fun hasBackups(link: String): Boolean = loginOf(link) != null

    /** [link] on the server in use, without asking any server. */
    fun currentLink(link: String): String {
        val login = loginOf(link) ?: return link
        return moved(link, login, serverInUse(login))
    }

    /**
     * [link] on the server to use now. The one in use is asked again after a few minutes, or at once
     * with [recheck], and then the others; when none answers, [link] on the one used so far.
     */
    suspend fun workingLink(link: String, recheck: Boolean = false): String {
        val login = loginOf(link) ?: return link
        val key = keyOf(login)
        val inUse = serverInUse(login)
        val now = Clock.System.now().toEpochMilliseconds()
        val last = answered.value?.takeIf { it.key == key }
        if (!recheck && last != null && now - last.atMillis in 0 until CHECKED_FOR_MILLIS) return moved(link, login, inUse)
        for (server in listOf(inUse) + (servers(login) - inUse)) {
            if (!answers(server, login)) continue
            answered.value = Answered(key, server, Clock.System.now().toEpochMilliseconds())
            return moved(link, login, server)
        }
        return moved(link, login, inUse)
    }

    /** The text at [url]; a link of the login is read from its next server when one does not answer. */
    suspend fun getText(url: String, headers: Map<String, String>): String {
        if (!hasBackups(url)) return fetch(url, headers)
        val link = workingLink(url)
        return try {
            fetch(link, headers)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (error.isRefusal()) throw error
            val other = workingLink(url, recheck = true)
            if (other == link) throw error
            fetch(other, headers)
        }
    }

    fun reset() {
        answered.value = null
    }

    private suspend fun answers(server: String, login: LiveTvXtreamSettings): Boolean {
        val url = "$server/player_api.php?username=${login.username.encodeURLParameter()}&password=${login.password.encodeURLParameter()}"
        return try {
            withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) { fetch(url, CHECK_HEADERS) } != null
        } catch (error: Exception) {
            // Stopped by the caller, not by the server.
            currentCoroutineContext().ensureActive()
            error.isRefusal()
        }
    }

    /** An answer of HTTP 4xx: the server is up and says no, as every server of the provider would. */
    private fun Exception.isRefusal(): Boolean = message?.let(HTTP_REFUSAL::containsMatchIn) == true

    private val HTTP_REFUSAL = Regex("""HTTP\D{0,12}4\d\d(?!\d)""")
    private val CHECK_HEADERS = mapOf("Accept" to "application/json, text/plain, */*", "User-Agent" to "Nuvio/1.0")

    private fun servers(login: LiveTvXtreamSettings): List<String> = listOf(login.serverUrl) + login.backupServers

    private fun serverInUse(login: LiveTvXtreamSettings): String =
        answered.value?.takeIf { it.key == keyOf(login) && it.server in servers(login) }?.server ?: login.serverUrl

    private fun keyOf(login: LiveTvXtreamSettings): String = "${login.serverUrl}\u0000${login.username}"

    private fun loginOf(link: String): LiveTvXtreamSettings? {
        val login = savedLogin()
        if (login.backupServers.isEmpty() || !login.isConfigured) return null
        val path = servers(login).firstNotNullOfOrNull { link.pathOn(it) } ?: return null
        val user = login.username.encodeURLParameter()
        val password = login.password.encodeURLParameter()
        val isOwn = when (path.substringBefore('?').substringBefore('/')) {
            "player_api.php", "xmltv.php", "get.php" ->
                path.substringAfter('?', "").split('&').let { "username=$user" in it && "password=$password" in it }
            "live", "movie", "series", "timeshift" -> path.substringAfter('/').startsWith("$user/$password/")
            else -> false
        }
        return login.takeIf { isOwn }
    }

    /** What follows [server] in this link, or null when it is not on it. */
    private fun String.pathOn(server: String): String? =
        if (startsWith("$server/", ignoreCase = true)) substring(server.length + 1) else null

    private fun moved(link: String, login: LiveTvXtreamSettings, server: String): String {
        val path = servers(login).firstNotNullOfOrNull { link.pathOn(it) } ?: return link
        return "$server/$path"
    }
}
