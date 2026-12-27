package com.nuvio.app.features.music

import com.nuvio.app.features.cloud.CloudLibraryFile
import com.nuvio.app.features.cloud.CloudLibraryItem
import com.nuvio.app.features.cloud.CloudLibraryItemType
import com.nuvio.app.features.cloud.isCloudAudioFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
internal data class RdTorrent(
    val id: String = "",
    val filename: String = "",
    val status: String = "",
    val files: List<RdFile> = emptyList(),
    val links: List<String> = emptyList(),
)

@Serializable
internal data class RdFile(val id: Int = 0, val path: String = "", val bytes: Long = 0, val selected: Int = 0)

/** Which of an account's torrents are worth opening, and which files in them are songs. No network here. */
internal object RealDebridSongs {
    private val VIDEO = Regex(
        """\bs\d{1,2}[ ._-]?e\d{1,3}\b|\bseason\b|\b(?:480|576|720|1080|2160)[pi]\b|\b(?:4k|uhd|x26[45]|h\.?26[45]|hevc|xvid|bluray|blu-ray|bdrip|brrip|web-?dl|webrip|hdtv|hdrip|dvdrip|remux)\b|\.(?:mkv|mp4|avi|m4v|ts|iso)$""",
        RegexOption.IGNORE_CASE,
    )
    private val MUSIC = Regex(
        """\b(?:flac|mp3|m4a|aac|alac|320|320kbps|v0|24-?bit|16-?bit|lossless|vinyl|discography|ost|soundtrack|album|cd)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** The list names no files, and opening every film of a big account costs a request each: only the likely ones, best first. */
    fun worthOpening(all: List<RdTorrent>): List<RdTorrent> =
        all.filter { it.id.isNotBlank() && it.status == "downloaded" && it.links.isNotEmpty() && !VIDEO.containsMatchIn(it.filename) }
            .sortedByDescending { MUSIC.containsMatchIn(it.filename) }

    /** Each song file with its own link. Files packed together into one archive have no links of their own. */
    fun of(torrent: RdTorrent): List<Pair<RdFile, String>> {
        val chosen = torrent.files.filter { it.selected == 1 }
        if (chosen.size != torrent.links.size) return emptyList()
        return chosen.zip(torrent.links).filter { (file, link) -> link.isNotBlank() && isCloudAudioFile(file.path, null) }
    }
}

/**
 * The songs in the viewer's own Real-Debrid account, for [DebridCloudMusic]. It is linked with a code typed at
 * real-debrid.com/device (their sign-in for open-source apps): no key is typed on the remote, only this device keeps
 * the link, and nothing goes through our server. Used for music only; films and series don't change.
 */
internal object RealDebridMusic {
    const val PROVIDER_ID = "realdebrid"
    private const val API = "https://api.real-debrid.com/rest/1.0"
    private const val OAUTH = "https://api.real-debrid.com/oauth/v2"
    /** Real-Debrid's public id for open-source apps; each viewer gets credentials of their own through it. */
    private const val OPEN_SOURCE_APP = "X245A4XAIBGVM"
    private const val KEY_ACCOUNT = "music_real_debrid"
    /** Their limit is 250 requests a minute for the whole account. */
    private const val OPEN_AT_ONCE = 4
    private const val OPEN_PER_READ = 60
    private const val READ_MS = 8_000L

    @Serializable
    private data class Account(val clientId: String, val clientSecret: String, val refresh: String, val access: String = "", val untilMs: Long = 0)

    @Serializable
    private data class DeviceCode(val device_code: String = "", val user_code: String = "", val interval: Int = 5, val expires_in: Int = 600)

    @Serializable
    private data class Credentials(val client_id: String = "", val client_secret: String = "")

    @Serializable
    private data class Token(val access_token: String = "", val refresh_token: String = "", val expires_in: Long = 0)

    @Serializable
    private data class Unrestricted(val download: String = "")

    /** What the viewer types, and where. */
    class Link internal constructor(val code: String, internal val device: String, internal val everySec: Int, internal val forSec: Int) {
        val page: String get() = "real-debrid.com/device"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val tokenLock = Mutex()
    private var account: Account? = null
    private var accountRead = false
    /** Torrents that were opened already: a finished one never changes. */
    private val opened = mutableMapOf<String, RdTorrent>()
    private val openedLock = Mutex()

    private val linkedFlow = MutableStateFlow(false)
    val linked: StateFlow<Boolean>
        get() {
            current()
            return linkedFlow
        }

    /** Tells one linked account from another. */
    val accountKey: String? get() = current()?.clientId

    private fun current(): Account? {
        if (!accountRead) {
            account = MusicPlatform.readSetting(KEY_ACCOUNT)?.let { runCatching { json.decodeFromString(Account.serializer(), it) }.getOrNull() }
            accountRead = true
            linkedFlow.value = account != null
        }
        return account
    }

    private fun save(value: Account?) {
        account = value
        accountRead = true
        MusicPlatform.writeSetting(KEY_ACCOUNT, value?.let { json.encodeToString(Account.serializer(), it) }.orEmpty())
        linkedFlow.value = value != null
    }

    // ---- linking ----

    suspend fun startLink(): Link? = quiet {
        val (status, body) = MusicPlatform.get("$OAUTH/device/code?client_id=$OPEN_SOURCE_APP&new_credentials=yes")
        if (status !in 200..299) return@quiet null
        val d = json.decodeFromString(DeviceCode.serializer(), body)
        Link(d.user_code, d.device_code, d.interval.coerceIn(3, 30), d.expires_in).takeIf { d.user_code.isNotBlank() && d.device_code.isNotBlank() }
    }

    /** Waits for the viewer to type the code. False: it ran out. */
    suspend fun awaitLink(link: Link): Boolean {
        repeat((link.forSec / link.everySec).coerceIn(1, 600)) {
            delay(link.everySec * 1000L)
            val mine = quiet {
                val (status, body) = MusicPlatform.get("$OAUTH/device/credentials?client_id=$OPEN_SOURCE_APP&code=${MusicPlatform.encode(link.device)}")
                if (status in 200..299) json.decodeFromString(Credentials.serializer(), body) else null
            }?.takeIf { it.client_id.isNotBlank() && it.client_secret.isNotBlank() } ?: return@repeat
            val token = quiet { token(mine.client_id, mine.client_secret, link.device).second } ?: return@repeat
            openedLock.withLock { opened.clear() }
            tokenLock.withLock { save(accountOf(mine.client_id, mine.client_secret, token)) }
            return true
        }
        return false
    }

    suspend fun unlink() {
        val access = current()?.access.orEmpty()
        tokenLock.withLock { save(null) }
        openedLock.withLock { opened.clear() }
        if (access.isNotBlank()) quiet { MusicPlatform.get("$API/disable_access_token", bearer(access)) }
    }

    private fun accountOf(id: String, secret: String, token: Token) =
        Account(id, secret, token.refresh_token, token.access_token, MusicPlatform.wallClockMs() + token.expires_in * 1000)

    /** HTTP status, and the token when there is one. [code]: the device code, later the refresh token. */
    private suspend fun token(id: String, secret: String, code: String): Pair<Int, Token?> {
        val form = listOf("client_id" to id, "client_secret" to secret, "code" to code, "grant_type" to "http://oauth.net/grant_type/device/1.0")
            .joinToString("&") { (k, v) -> "$k=${MusicPlatform.encode(v)}" }
        val (status, body) = MusicPlatform.post("$OAUTH/token", "application/x-www-form-urlencoded", form)
        if (status !in 200..299) return status to null
        return status to json.decodeFromString(Token.serializer(), body).takeIf { it.access_token.isNotBlank() && it.refresh_token.isNotBlank() }
    }

    private suspend fun access(): String = tokenLock.withLock {
        val a = current() ?: throw MusicAddonException("Real-Debrid is not linked")
        if (a.access.isNotBlank() && MusicPlatform.wallClockMs() < a.untilMs - 60_000) return@withLock a.access
        val (status, token) = token(a.clientId, a.clientSecret, a.refresh)
        if (token == null) {
            // The viewer took the permission back on their site: show it as not linked. Anything else can pass.
            if (status == 401 || status == 403) save(null)
            throw MusicAddonException("Real-Debrid sign-in: HTTP $status")
        }
        accountOf(a.clientId, a.clientSecret, token).also(::save).access
    }

    private fun bearer(access: String) = mapOf("Authorization" to "Bearer $access")

    // ---- songs ----

    /** [complete] is false when there is more to open: the next reading goes on from there. */
    class Songs(val items: List<CloudLibraryItem>, val complete: Boolean)

    suspend fun read(): Songs {
        if (current() == null) return Songs(emptyList(), complete = true)
        val auth = bearer(access())
        val (status, body) = MusicPlatform.get("$API/torrents?limit=5000", auth)
        // 204: an empty account
        if (status !in 200..299) throw MusicAddonException("Real-Debrid: HTTP $status")
        val all = if (body.isBlank()) emptyList() else json.decodeFromString(ListSerializer(RdTorrent.serializer()), body)
        val likely = RealDebridSongs.worthOpening(all)
        val waiting = openedLock.withLock { likely.filter { it.id !in opened } }
        withTimeoutOrNull(READ_MS) {
            for (group in waiting.take(OPEN_PER_READ).chunked(OPEN_AT_ONCE)) {
                val answers = coroutineScope { group.map { async { open(it, auth) } }.awaitAll() }
                // Asked too much, or their side is down: the rest waits for the next reading.
                if (answers.any { !it }) break
            }
        }
        return openedLock.withLock {
            Songs(likely.mapNotNull { opened[it.id]?.let(::itemOf) }, complete = likely.all { it.id in opened })
        }
    }

    private suspend fun open(torrent: RdTorrent, auth: Map<String, String>): Boolean = quiet {
        val (status, body) = MusicPlatform.get("$API/torrents/info/${MusicPlatform.encode(torrent.id)}", auth)
        // 404: deleted meanwhile, nothing to open
        if (status !in 200..299 && status != 404) return@quiet false
        val info = if (status == 404) torrent else json.decodeFromString(RdTorrent.serializer(), body)
        openedLock.withLock { opened[torrent.id] = info }
        true
    } ?: false

    private fun itemOf(torrent: RdTorrent): CloudLibraryItem? {
        val songs = RealDebridSongs.of(torrent)
        if (songs.isEmpty()) return null
        return CloudLibraryItem(
            providerId = PROVIDER_ID,
            providerName = "Real-Debrid",
            id = torrent.id,
            type = CloudLibraryItemType.Torrent,
            name = torrent.filename,
            // Not a playable link yet: [stream] turns it into one.
            files = songs.map { (file, link) ->
                CloudLibraryFile(
                    id = file.id.toString(),
                    name = file.path.substringAfterLast('/'),
                    sizeBytes = file.bytes,
                    playable = false,
                    playbackUrl = link,
                    isAudio = true,
                )
            },
        )
    }

    suspend fun stream(file: CloudLibraryFile): String {
        val link = file.playbackUrl ?: throw MusicAddonException("Not playable")
        val (status, body) = MusicPlatform.post("$API/unrestrict/link", "application/x-www-form-urlencoded", "link=${MusicPlatform.encode(link)}", bearer(access()))
        if (status !in 200..299) throw MusicAddonException("Real-Debrid: HTTP $status")
        return json.decodeFromString(Unrestricted.serializer(), body).download.ifBlank { throw MusicAddonException("Real-Debrid gave no link") }
    }

    private suspend fun <T> quiet(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}
