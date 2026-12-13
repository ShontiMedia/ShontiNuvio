package com.nuvio.app.features.telegram.live

import co.touchlab.kermit.Logger
import com.nuvio.app.shonti.ShontiStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

/**
 * ShontiNuvio: the viewer's Telegram live broadcasts in Live TV (phone port of the TV app's Telegram live).
 * Channels come from the viewer's own Telegram account: the ones they picked on the Shonti page, plus (by
 * default) any channel or group of theirs that is broadcasting right now. They show in Live TV as the
 * "טלגרם לייב" group, played from a local HLS server on this device (127.0.0.1), never synced anywhere.
 */
object TelegramLive {
    private val log = Logger.withTag("TelegramLive")
    private const val KEY_ENABLED = "tglive_enabled"
    private const val KEY_AUTO = "tglive_auto"
    private const val KEY_PICKED = "tglive_picked"
    private const val FULL_INFO_EVERY_MS = 60_000L
    private const val MAX_FULL_INFO_READS = 400
    private const val PHOTO_CACHE = 64
    val GROUP: String get() = com.nuvio.app.shonti.heEn("טלגרם לייב", "Telegram Live")
    /** The Live TV playlist id of the Telegram channels. */
    const val PLAYLIST_ID = "telegram-live"

    enum class State { Live, Offline, Scheduled, Unsupported }

    data class Broadcast(val chatId: Long, val title: String, val state: State, val groupCallId: Int = 0, val scheduledAt: Int = 0)

    data class Channel(val chatId: Long, val title: String, val isChannel: Boolean, val state: State, val picked: Boolean)

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = HashMap<Long, TelegramLiveSession>()
    private val sessionsLock = Mutex()
    private val photos = LinkedHashMap<Long, ByteArray>()
    private val photosLock = Mutex()
    private var started = false

    private val mutableRevision = MutableStateFlow(0)
    /** Bumps when the picked channels, the switches or the sign-in change: Live TV reloads the Telegram group. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    internal fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /** Starts the local server and follows sign-in; safe to call more than once. */
    fun start() {
        if (started || !isSupported) return
        started = true
        TelegramLiveServer.start()
        scope.launch {
            TelegramLivePlatform.signedIn.distinctUntilChanged().collect { mutableRevision.value++ }
        }
    }

    val isSupported: Boolean get() = runCatching { TelegramLivePlatform.isSupported() }.getOrDefault(false)

    /** Live TV shows the Telegram group: Telegram is signed in (or will be) and the switch is on. */
    val isShownInLiveTv: Boolean
        get() = isSupported && enabled && (TelegramLivePlatform.isSignedIn() || TelegramLivePlatform.hasSession())

    var enabled: Boolean
        get() = ShontiStorage.getString(KEY_ENABLED) != "0"
        set(value) { ShontiStorage.putString(KEY_ENABLED, if (value) "1" else "0"); changed() }

    /** Adds the viewer's channels that are broadcasting now, without picking them. */
    var autoLive: Boolean
        get() = ShontiStorage.getString(KEY_AUTO) != "0"
        set(value) { ShontiStorage.putString(KEY_AUTO, if (value) "1" else "0"); changed() }

    fun picked(): Set<Long> =
        ShontiStorage.getString(KEY_PICKED).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    fun setPicked(chatId: Long, on: Boolean) {
        val next = picked().let { if (on) it + chatId else it - chatId }
        ShontiStorage.putString(KEY_PICKED, next.joinToString(",").ifEmpty { null })
        changed()
    }

    /** Telegram was disconnected: the picks came from that account. */
    fun clear() {
        ShontiStorage.putString(KEY_PICKED, null)
        scope.launch {
            sessionsLock.withLock { sessions.values.forEach { it.stop() }; sessions.clear() }
            photosLock.withLock { photos.clear() }
        }
        changed()
    }

    private fun changed() {
        mutableRevision.value++
    }

    /** What [chatId]'s broadcast is doing now, or null when the chat cannot be read. */
    suspend fun broadcast(chatId: Long): Broadcast? {
        var chat = TelegramLivePlatform.chat(chatId) ?: return null
        if (chat.groupCallId == 0 && chat.supergroupId != 0L) {
            TelegramLivePlatform.loadSupergroupFullInfo(chat.supergroupId)
            chat = TelegramLivePlatform.chat(chatId) ?: chat
        }
        return broadcastOf(chat)
    }

    private suspend fun broadcastOf(chat: TgLiveChat): Broadcast {
        val callId = chat.groupCallId
        if (callId == 0) return Broadcast(chat.id, chat.title, State.Offline)
        val call = TelegramLivePlatform.groupCall(callId)
            ?: return Broadcast(chat.id, chat.title, State.Offline, callId)
        val state = when {
            call.scheduledStartDate != 0 -> State.Scheduled
            !call.isActive -> State.Offline
            // An ordinary voice/video chat needs a call engine (WebRTC); only channel live streams are files.
            !call.isRtmpStream -> State.Unsupported
            else -> State.Live
        }
        return Broadcast(chat.id, chat.title, state, callId, call.scheduledStartDate)
    }

    /** The viewer's channels and groups (main list, then archived), broadcasting ones first. */
    suspend fun channels(): List<Channel> {
        if (!TelegramLivePlatform.isSignedIn()) return emptyList()
        val picked = picked()
        val ids = LinkedHashSet<Long>()
        ids += TelegramLivePlatform.chatIds(archive = false, limit = 500)
        ids += TelegramLivePlatform.chatIds(archive = true, limit = 500)
        ids += picked
        var chats = ids.mapNotNull { id -> TelegramLivePlatform.chat(id)?.takeIf { it.isGroupOrChannel } }
        chats = withKnownBroadcasts(chats)
        val result = chats.map { chat ->
            val state = if (chat.groupCallId != 0) broadcastOf(chat).state else State.Offline
            Channel(chat.id, chat.title, chat.isChannel, state, chat.id in picked)
        }
        log.d { "Live check: ${result.size} chats, ${result.count { it.state == State.Live }} live" }
        return result.sortedWith(compareBy<Channel> { it.state != State.Live }.thenBy { !it.picked })
    }

    /** When each channel's full info was last read for its broadcast (see [withKnownBroadcasts]). */
    private val fullInfoReadAt = HashMap<Long, Long>()
    private val fullInfoLock = Mutex()

    /**
     * TDLib's chat list only says a channel has a broadcast on; the broadcast's id stays 0 until the channel's
     * full info is read. So for supergroups and channels showing none, read the full info (a few at a time, at
     * most once a minute per chat) and read the chat again.
     */
    private suspend fun withKnownBroadcasts(chats: List<TgLiveChat>): List<TgLiveChat> = coroutineScope {
        val now = now()
        val unknown = fullInfoLock.withLock {
            chats.filter { chat ->
                chat.supergroupId != 0L && chat.groupCallId == 0 && now - (fullInfoReadAt[chat.id] ?: 0L) > FULL_INFO_EVERY_MS
            }.take(MAX_FULL_INFO_READS).onEach { fullInfoReadAt[it.id] = now }
        }
        if (unknown.isEmpty()) return@coroutineScope chats
        val permits = Semaphore(4)
        val refreshed = unknown.map { chat ->
            async {
                permits.withPermit {
                    TelegramLivePlatform.loadSupergroupFullInfo(chat.supergroupId)
                    TelegramLivePlatform.chat(chat.id)
                }
            }
        }.awaitAll().filterNotNull().associateBy { it.id }
        chats.map { refreshed[it.id] ?: it }
    }

    /** What Live TV lists: picked channels, plus the viewer's live ones when [autoLive] is on. */
    suspend fun playlistChannels(): List<Channel> {
        if (!isShownInLiveTv) return emptyList()
        // Live TV can load before Telegram finished signing in at app start.
        if (!awaitSignedIn()) return emptyList()
        val picked = picked()
        if (!autoLive) {
            return picked.mapNotNull { id ->
                val broadcast = runCatching { broadcast(id) }.getOrNull() ?: return@mapNotNull null
                Channel(id, broadcast.title, true, broadcast.state, true)
            }
        }
        return channels().filter { it.picked || it.state == State.Live }
    }

    suspend fun awaitSignedIn(timeoutMs: Long = 20_000L): Boolean =
        withTimeoutOrNull(timeoutMs) { TelegramLivePlatform.signedIn.first { it }; true } ?: false

    /** The playing session of [chatId], started when there is none. */
    suspend fun session(chatId: Long): TelegramLiveSession = sessionsLock.withLock {
        sessions[chatId]?.takeIf { !it.ended }?.let { return@withLock it.also { s -> s.touch() } }
        // One broadcast at a time: zapping to another channel leaves the previous broadcast.
        sessions.values.forEach { it.stop() }
        sessions.clear()
        TelegramLiveSession(chatId, scope).also {
            sessions[chatId] = it
            it.start()
        }
    }

    suspend fun existingSession(chatId: Long): TelegramLiveSession? = sessionsLock.withLock { sessions[chatId] }

    internal fun sessionEnded(session: TelegramLiveSession) {
        scope.launch { sessionsLock.withLock { if (sessions[session.chatId] === session) sessions.remove(session.chatId) } }
    }

    /** The channel's photo, downloaded once and kept in memory. */
    suspend fun photo(chatId: Long): ByteArray? {
        photosLock.withLock { photos[chatId] }?.let { return it }
        val chat = TelegramLivePlatform.chat(chatId) ?: return null
        if (chat.photoFileId == 0) return null
        val bytes = TelegramLivePlatform.downloadSmallFile(chat.photoFileId)?.takeIf { it.isNotEmpty() } ?: return null
        photosLock.withLock {
            photos[chatId] = bytes
            while (photos.size > PHOTO_CACHE) photos.remove(photos.keys.first())
        }
        return bytes
    }
}
