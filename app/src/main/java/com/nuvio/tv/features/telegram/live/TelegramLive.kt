package com.nuvio.tv.features.telegram.live

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramClient
import com.nuvio.tv.features.telegram.TelegramRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi

/**
 * ShontiNuvio: the viewer's Telegram live broadcasts in Live TV. Channels come from the viewer's own Telegram
 * account: the ones they picked on the Shonti page, plus (by default) any channel or group of theirs that is
 * broadcasting right now. They show in Live TV as the "טלגרם לייב" source, a playlist served by
 * [TelegramLiveServer] on this device only (never synced to the Nuvio account).
 */
object TelegramLive {
    private const val TAG = "TelegramLive"
    private const val PREFS = "telegram_live"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTO = "auto_live"
    private const val KEY_PICKED = "picked"
    private const val KEY_ACCESS = "access_key"
    private const val FULL_INFO_EVERY_MS = 60_000L
    private const val MAX_FULL_INFO_READS = 400
    val GROUP: String get() = com.nuvio.tv.shonti.heEn("טלגרם לייב", "Telegram Live")
    /** The Live TV source id of the Telegram playlist; Live TV never saves or syncs it. */
    const val SOURCE_ID = "telegram-live"

    enum class State { Live, Offline, Scheduled, Unsupported }

    data class Broadcast(val chatId: Long, val title: String, val state: State, val groupCallId: Int = 0, val scheduledAt: Int = 0)

    data class Channel(val chatId: Long, val title: String, val isChannel: Boolean, val state: State, val picked: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: SharedPreferences? = null
    private var photosDir: File? = null
    private val sessions = ConcurrentHashMap<Long, TelegramLiveSession>()

    private val mutableRevision = MutableStateFlow(0)
    /** Bumps when the picked channels or the switches change. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    fun initialize(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        photosDir = File(context.cacheDir, "telegram_live_photos").apply { mkdirs() }
        // ShontiNuvio (speed): the local server starts when Live TV first asks for the Telegram playlist
        // (TelegramLiveServer.playlistUrl), not with the app, so viewers without Telegram never run it.
        // Signed in or out: Live TV gains or loses the Telegram source.
        scope.launch {
            TelegramClient.authState
                .map { it is TelegramAuthState.Ready }
                .distinctUntilChanged()
                .collect { runCatching { com.nuvio.tv.reshaped.livetv.LiveTvRepository.syncTelegramSource() } }
        }
    }

    /** Kept between launches: saved channel lists hold the header. */
    internal val access: TelegramLiveAccess by lazy {
        val saved = prefs?.getString(KEY_ACCESS, null)
        TelegramLiveAccess(saved ?: TelegramLiveAccess.newKey().also { prefs?.edit()?.putString(KEY_ACCESS, it)?.apply() })
    }

    /** Live TV shows the Telegram source: Telegram is signed in and the switch is on. */
    val isShownInLiveTv: Boolean
        get() = enabled && (TelegramRepository.isAuthenticated() || TelegramRepository.hasSession())

    var enabled: Boolean
        get() = prefs?.getBoolean(KEY_ENABLED, true) ?: false
        set(value) { prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply(); changed() }

    /** Adds the viewer's channels that are broadcasting now, without picking them. */
    var autoLive: Boolean
        get() = prefs?.getBoolean(KEY_AUTO, true) ?: true
        set(value) { prefs?.edit()?.putBoolean(KEY_AUTO, value)?.apply(); changed() }

    fun picked(): Set<Long> =
        prefs?.getStringSet(KEY_PICKED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun setPicked(chatId: Long, on: Boolean) {
        val next = picked().let { if (on) it + chatId else it - chatId }
        prefs?.edit()?.putStringSet(KEY_PICKED, next.map { it.toString() }.toSet())?.apply()
        changed()
    }

    /** Telegram was disconnected: the picks came from that account. */
    fun clear() {
        prefs?.edit()?.remove(KEY_PICKED)?.apply()
        sessions.values.forEach { it.stop() }
        sessions.clear()
        photosDir?.listFiles()?.forEach { it.delete() }
        changed()
    }

    private fun changed() {
        mutableRevision.value++
        runCatching { com.nuvio.tv.reshaped.livetv.LiveTvRepository.syncTelegramSource() }
    }

    private suspend fun request(function: TdApi.Function<out TdApi.Object>): TdApi.Object? =
        runCatching { TelegramClient.sendRequest(function, 15_000L) }.getOrNull()

    /** What [chatId]'s broadcast is doing now, or null when the chat cannot be read. */
    suspend fun broadcast(chatId: Long): Broadcast? {
        var chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return null
        val supergroup = chat.type as? TdApi.ChatTypeSupergroup
        if ((chat.videoChat?.groupCallId ?: 0) == 0 && supergroup != null) {
            request(TdApi.GetSupergroupFullInfo(supergroup.supergroupId))
            chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: chat
        }
        return broadcastOf(chat)
    }

    private suspend fun broadcastOf(chat: TdApi.Chat): Broadcast {
        val callId = chat.videoChat?.groupCallId ?: 0
        if (callId == 0) return Broadcast(chat.id, chat.title, State.Offline)
        val call = request(TdApi.GetGroupCall(callId)) as? TdApi.GroupCall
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
        if (!TelegramRepository.isAuthenticated()) return emptyList()
        val picked = picked()
        val ids = LinkedHashSet<Long>()
        for (list in listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            request(TdApi.LoadChats(list, 300))
            (request(TdApi.GetChats(list, 500)) as? TdApi.Chats)?.chatIds?.forEach { ids += it }
        }
        ids += picked
        var chats = ids.mapNotNull { id ->
            val chat = request(TdApi.GetChat(id)) as? TdApi.Chat ?: return@mapNotNull null
            if (chat.type is TdApi.ChatTypeSupergroup || chat.type is TdApi.ChatTypeBasicGroup) chat else null
        }
        chats = withKnownBroadcasts(chats)
        val result = chats.map { chat ->
            val isChannel = (chat.type as? TdApi.ChatTypeSupergroup)?.isChannel == true
            val state = if ((chat.videoChat?.groupCallId ?: 0) != 0) broadcastOf(chat).state else State.Offline
            Channel(chat.id, chat.title, isChannel, state, chat.id in picked)
        }
        Log.d(TAG, "Live check: ${result.size} chats, ${result.count { it.state == State.Live }} live")
        return result.sortedWith(compareBy<Channel> { it.state != State.Live }.thenBy { !it.picked })
    }

    /** When each channel's full info was last read for its broadcast (see [withKnownBroadcasts]). */
    private val fullInfoReadAt = ConcurrentHashMap<Long, Long>()

    /**
     * TDLib's chat list only says a channel has a broadcast on; the broadcast's id (Chat.videoChat.groupCallId)
     * stays 0 until the channel's full info is read. So for channels and groups showing none, read the full info
     * (a few at a time, at most once a minute per chat) and read the chat again.
     */
    private suspend fun withKnownBroadcasts(chats: List<TdApi.Chat>): List<TdApi.Chat> = coroutineScope {
        val now = System.currentTimeMillis()
        val unknown = chats.filter { chat ->
            chat.type is TdApi.ChatTypeSupergroup && (chat.videoChat?.groupCallId ?: 0) == 0 &&
                now - (fullInfoReadAt[chat.id] ?: 0L) > FULL_INFO_EVERY_MS
        }.take(MAX_FULL_INFO_READS)
        if (unknown.isEmpty()) return@coroutineScope chats
        val permits = Semaphore(4)
        val refreshed = unknown.map { chat ->
            async {
                permits.withPermit {
                    val supergroupId = (chat.type as TdApi.ChatTypeSupergroup).supergroupId
                    request(TdApi.GetSupergroupFullInfo(supergroupId))
                    fullInfoReadAt[chat.id] = System.currentTimeMillis()
                    request(TdApi.GetChat(chat.id)) as? TdApi.Chat
                }
            }
        }.awaitAll().filterNotNull().associateBy { it.id }
        chats.map { refreshed[it.id] ?: it }
    }

    /** What the Live TV playlist lists: picked channels, plus the viewer's live ones when [autoLive] is on. */
    suspend fun playlistChannels(): List<Channel> {
        if (!isShownInLiveTv) return emptyList()
        // Live TV can load before Telegram finished signing in at app start.
        awaitSignedIn()
        val picked = picked()
        if (!autoLive) {
            return picked.mapNotNull { id ->
                val broadcast = broadcast(id) ?: return@mapNotNull null
                Channel(id, broadcast.title, true, broadcast.state, true)
            }
        }
        return channels().filter { it.picked || it.state == State.Live }
    }

    suspend fun awaitSignedIn(timeoutMs: Long = 20_000L): Boolean =
        withTimeoutOrNull(timeoutMs) { TelegramClient.authState.first { it is TelegramAuthState.Ready }; true } ?: false

    /** The playing session of [chatId], started when there is none. */
    fun session(chatId: Long): TelegramLiveSession {
        sessions[chatId]?.takeIf { !it.ended }?.let { return it.also { s -> s.touch() } }
        synchronized(sessions) {
            sessions[chatId]?.takeIf { !it.ended }?.let { return it }
            // One broadcast at a time: zapping to another channel leaves the previous broadcast.
            sessions.values.forEach { it.stop() }
            sessions.clear()
            return TelegramLiveSession(chatId, scope).also {
                sessions[chatId] = it
                it.start()
            }
        }
    }

    fun existingSession(chatId: Long): TelegramLiveSession? = sessions[chatId]

    internal fun sessionEnded(session: TelegramLiveSession) {
        sessions.remove(session.chatId, session)
    }

    /** The channel's photo, downloaded once and kept in the cache. */
    suspend fun photo(chatId: Long): File? {
        val dir = photosDir ?: return null
        val cached = File(dir, "${chatId}.jpg")
        if (cached.isFile && cached.length() > 0 && System.currentTimeMillis() - cached.lastModified() < 7L * 24 * 3600 * 1000) return cached
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return null
        val file = chat.photo?.big ?: chat.photo?.small ?: return null
        val downloaded = runCatching {
            TelegramClient.sendRequest(TdApi.DownloadFile(file.id, 1, 0, 0, true), 30_000L) as? TdApi.File
        }.getOrNull()
        val path = downloaded?.local?.path?.takeIf { downloaded.local.isDownloadingCompleted && it.isNotBlank() } ?: return null
        return runCatching { File(path).copyTo(cached, overwrite = true) }
            .onFailure { Log.w(TAG, "Unable to keep the photo of $chatId", it) }
            .getOrNull()
    }
}
