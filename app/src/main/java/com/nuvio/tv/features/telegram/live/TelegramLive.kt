package com.nuvio.tv.features.telegram.live

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramClient
import com.nuvio.tv.features.telegram.TelegramRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
    private const val FILE_NAME = "telegram_live_channels.json"
    /** How many chats are asked about between two updates of the list on screen. */
    private const val CHECK_BATCH = 24
    /** How long the very first Live TV playlist waits for a broadcast to be found. */
    private const val FIRST_PLAYLIST_WAIT_MS = 60_000L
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

    private val list = TelegramLiveList()
    private val fileLock = Any()
    private var file: File? = null
    private var checkJob: Job? = null
    /** Set when a refresh was asked for while a check ran: that check starts over once it is done. */
    private var forceAgain = false
    /** Bumps when Telegram is disconnected, so a check that is still running saves nothing of that account. */
    @Volatile private var account = 0

    private val mutableKnown = MutableStateFlow<List<Channel>?>(null)
    /**
     * The viewer's channels and groups, broadcasting ones first, as last known; null before the first check found
     * any. Kept between visits and app starts, and updated while [refresh] asks Telegram again.
     */
    val known: StateFlow<List<Channel>?> = mutableKnown.asStateFlow()

    private val mutableChecking = MutableStateFlow(false)
    /** A check is running: channels not asked about yet still show as offline. */
    val checking: StateFlow<Boolean> = mutableChecking.asStateFlow()

    private val mutableRevision = MutableStateFlow(0)
    /** Bumps when the picked channels or the switches change. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    fun initialize(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        photosDir = File(context.cacheDir, "telegram_live_photos").apply { mkdirs() }
        file = File(context.applicationContext.filesDir, FILE_NAME)
        scope.launch { loaded.value }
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

    /** Reads the channels of the last visit, once. */
    private val loaded = lazy {
        runCatching { file?.takeIf { it.isFile }?.readText()?.let(list::readJson) }
            .onFailure { Log.w(TAG, "Unable to read the known channels", it) }
        publish()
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
        synchronized(this) {
            account++
            forceAgain = false
            checkJob?.cancel()
        }
        list.clear()
        synchronized(fileLock) { file?.delete() }
        mutableKnown.value = null
        changed()
    }

    private fun changed() {
        publish()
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
        val call = groupCall(callId) ?: return Broadcast(chat.id, chat.title, State.Offline, callId)
        return Broadcast(chat.id, chat.title, stateOf(call), callId, call.scheduledStartDate)
    }

    private suspend fun groupCall(callId: Int): TdApi.GroupCall? =
        request(TdApi.GetGroupCall(callId)) as? TdApi.GroupCall

    private fun stateOf(call: TdApi.GroupCall): State =
        when {
            call.scheduledStartDate != 0 -> State.Scheduled
            !call.isActive -> State.Offline
            // An ordinary voice/video chat needs a call engine (WebRTC); only channel live streams are files.
            !call.isRtmpStream -> State.Unsupported
            else -> State.Live
        }

    /** What [chatId]'s broadcast is doing, by the id its chat shows; null when Telegram did not answer. */
    private suspend fun knownState(chatId: Long): State? {
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return null
        val callId = chat.videoChat?.groupCallId ?: 0
        return if (callId == 0) State.Offline else groupCall(callId)?.let(::stateOf)
    }

    /**
     * Asks Telegram which of the viewer's channels broadcast now, in the background: [known] fills up while it runs,
     * and leaving the screen does not stop it. Only channels whose answer is old are asked (see [TelegramLiveList.plan]);
     * [force] is the viewer's own refresh.
     */
    fun refresh(force: Boolean = false) {
        synchronized(this) {
            if (checkJob?.isActive == true) {
                if (force) forceAgain = true
                return
            }
            mutableChecking.value = true
            checkJob = scope.launch {
                val self = coroutineContext[Job]
                try {
                    var forced = force
                    while (true) {
                        askTelegram(forced, account)
                        val again = synchronized(this@TelegramLive) { forceAgain.also { forceAgain = false } }
                        if (!again) break
                        forced = true
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w(TAG, "Live check failed", error)
                } finally {
                    synchronized(this@TelegramLive) { if (checkJob === self) mutableChecking.value = false }
                }
            }
        }
    }

    private suspend fun askTelegram(force: Boolean, startedFor: Int) {
        loaded.value
        if (!awaitSignedIn()) return
        val chats = readChats() ?: return
        if (startedFor != account) return
        list.setChats(chats)
        publish()
        val plan = list.plan(picked(), System.currentTimeMillis(), force)
        // The ones on screen first, then the others, showing what was found after every few.
        for (batch in listOf(plan.first) + plan.rest.chunked(CHECK_BATCH)) {
            if (batch.isEmpty()) continue
            checkStates(batch)
            if (startedFor != account) return
            publish()
            // Kept as it goes: closing the app halfway does not start the check over next time.
            save(startedFor)
        }
        val now = list.entries()
        Log.d(TAG, "Live check: ${plan.first.size + plan.rest.size} of ${now.size} chats asked, ${now.count { it.state == State.Live }} live")
    }

    /** The viewer's channels and groups (main list, then archived, then picked ones), or null when Telegram did not answer. */
    private suspend fun readChats(): List<TelegramLiveList.Entry>? {
        val ids = LinkedHashSet<Long>()
        for (chatList in listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            request(TdApi.LoadChats(chatList, 300))
            val found = request(TdApi.GetChats(chatList, 500)) as? TdApi.Chats ?: return null
            found.chatIds.forEach { ids += it }
        }
        ids += picked()
        return ids.mapNotNull { id ->
            val chat = request(TdApi.GetChat(id)) as? TdApi.Chat ?: return@mapNotNull null
            when (val type = chat.type) {
                is TdApi.ChatTypeSupergroup -> TelegramLiveList.Entry(id, chat.title, type.isChannel)
                is TdApi.ChatTypeBasicGroup -> TelegramLiveList.Entry(id, chat.title, false)
                else -> null
            }
        }
    }

    /**
     * TDLib's chat list only says a channel has a broadcast on; the broadcast's id (Chat.videoChat.groupCallId)
     * stays 0 until the channel's full info is read. So for chats showing none, read the full info (a few at a
     * time) and read the chat again.
     */
    private suspend fun checkStates(chatIds: List<Long>) = coroutineScope {
        val permits = Semaphore(4)
        chatIds.map { id ->
            async {
                permits.withPermit {
                    val chat = request(TdApi.GetChat(id)) as? TdApi.Chat
                    val supergroup = chat?.type as? TdApi.ChatTypeSupergroup
                    val fullInfoRead = supergroup == null || (chat.videoChat?.groupCallId ?: 0) != 0 ||
                        request(TdApi.GetSupergroupFullInfo(supergroup.supergroupId)) != null
                    // "Offline" counts only when the full info was read; an id that is known says enough without it.
                    val state = knownState(id)?.takeIf { fullInfoRead || it != State.Offline }
                    val now = System.currentTimeMillis()
                    if (state != null) list.setState(id, state, now) else list.setUnanswered(id, now)
                }
            }
        }.awaitAll()
    }

    /** Telegram says a broadcast started or ended in [chatId]: the list follows without a new check. */
    internal fun onVideoChat(chatId: Long, groupCallId: Int) {
        if (list.entry(chatId) == null) return
        val startedFor = account
        scope.launch {
            val state = if (groupCallId == 0) State.Offline else knownState(chatId) ?: return@launch
            if (startedFor != account || list.entry(chatId)?.state == state) return@launch
            list.setState(chatId, state, System.currentTimeMillis())
            publish()
            save(startedFor)
        }
    }

    /** Shows what [list] holds now, and has Live TV read its playlist again when that changed. */
    private fun publish() {
        val picked = picked()
        val inPlaylist: List<Channel>
        val before: List<Channel>
        synchronized(mutableKnown) {
            before = mutableKnown.value.orEmpty().filter(::isListed)
            val channels = list.entries()
                .map { Channel(it.chatId, it.title, it.isChannel, it.state, it.chatId in picked) }
                .sortedWith(compareBy<Channel> { it.state != State.Live }.thenBy { !it.picked })
            if (channels.isEmpty() && mutableKnown.value == null) return
            mutableKnown.value = channels
            inPlaylist = channels.filter(::isListed)
        }
        if (autoLive && inPlaylist != before) runCatching { com.nuvio.tv.reshaped.livetv.LiveTvRepository.syncTelegramSource() }
    }

    private fun isListed(channel: Channel) = channel.picked || channel.state == State.Live

    private fun save(startedFor: Int) {
        synchronized(fileLock) {
            if (startedFor != account) return
            val target = file ?: return
            runCatching {
                val part = File(target.path + ".part")
                part.writeText(list.toJson())
                if (!part.renameTo(target)) part.delete()
            }.onFailure { Log.w(TAG, "Unable to keep the known channels", it) }
        }
    }

    /** What the Live TV playlist lists: picked channels, plus the viewer's live ones when [autoLive] is on. */
    suspend fun playlistChannels(): List<Channel> {
        if (!isShownInLiveTv) return emptyList()
        if (!autoLive) {
            // Live TV can load before Telegram finished signing in at app start.
            awaitSignedIn()
            return picked().mapNotNull { id ->
                val broadcast = broadcast(id) ?: return@mapNotNull null
                Channel(id, broadcast.title, true, broadcast.state, true)
            }
        }
        // What is known comes at once; what the check finds makes Live TV read this again (see [publish]).
        loaded.value
        refresh()
        val ready = known.value.orEmpty().filter(::isListed)
        if (ready.isNotEmpty()) return ready
        withTimeoutOrNull(FIRST_PLAYLIST_WAIT_MS) {
            combine(known, checking) { channels, busy -> !busy || channels.orEmpty().any(::isListed) }.first { it }
        }
        return known.value.orEmpty().filter(::isListed)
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
