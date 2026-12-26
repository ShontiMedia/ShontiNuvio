package com.nuvio.app.features.telegram.live

import co.touchlab.kermit.Logger
import com.nuvio.app.shonti.ShontiStorage
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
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
    private const val KEY_KNOWN = "tglive_known"
    /** How many chats are asked about between two updates of the list on screen. */
    private const val CHECK_BATCH = 24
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

    private val list = MutableStateFlow(TelegramLiveList())
    private val loadLock = Mutex()
    private var loaded = false
    /** Set when a refresh was asked for while a check ran: that check starts over once it is done. */
    private val forceAgain = MutableStateFlow(false)
    /** Bumps when Telegram is disconnected, so a check that is still running keeps nothing of that account. */
    private val account = MutableStateFlow(0)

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
    /** Bumps when the channels Live TV lists, the switches or the sign-in change: Live TV reloads the Telegram group. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    internal fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /** Starts the local server and follows sign-in; safe to call more than once. */
    fun start() {
        if (started || !isSupported) return
        started = true
        TelegramLiveServer.start()
        scope.launch {
            TelegramLivePlatform.signedIn.distinctUntilChanged().collect { mutableRevision.update { it + 1 } }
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
        account.update { it + 1 }
        forceAgain.value = false
        list.value = TelegramLiveList()
        ShontiStorage.putString(KEY_KNOWN, null)
        mutableKnown.value = null
        ShontiStorage.putString(KEY_PICKED, null)
        scope.launch {
            sessionsLock.withLock { sessions.values.forEach { it.stop() }; sessions.clear() }
            photosLock.withLock { photos.clear() }
        }
        changed()
    }

    private fun changed() {
        publish()
        mutableRevision.update { it + 1 }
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
        return Broadcast(chat.id, chat.title, stateOf(call), callId, call.scheduledStartDate)
    }

    private fun stateOf(call: TgLiveCall): State =
        when {
            call.scheduledStartDate != 0 -> State.Scheduled
            !call.isActive -> State.Offline
            // An ordinary voice/video chat needs a call engine (WebRTC); only channel live streams are files.
            !call.isRtmpStream -> State.Unsupported
            else -> State.Live
        }

    /** What [chatId]'s broadcast is doing, by the id its chat shows; null when Telegram did not answer. */
    private suspend fun knownState(chatId: Long): State? {
        val callId = (TelegramLivePlatform.chat(chatId) ?: return null).groupCallId
        return if (callId == 0) State.Offline else TelegramLivePlatform.groupCall(callId)?.let(::stateOf)
    }

    /** Reads the channels of the last visit, once. */
    private suspend fun loadKnown() = loadLock.withLock {
        if (loaded) return@withLock
        loaded = true
        ShontiStorage.getString(KEY_KNOWN)?.let(TelegramLiveList::fromJson)?.let { list.value = it }
        publish()
    }

    /**
     * Asks Telegram which of the viewer's channels broadcast now, in the background: [known] fills up while it runs,
     * and leaving the screen does not stop it. Only channels whose answer is old are asked (see [TelegramLiveList.plan]);
     * [force] is the viewer's own refresh.
     */
    fun refresh(force: Boolean = false) {
        if (!mutableChecking.compareAndSet(expect = false, update = true)) {
            if (force) forceAgain.value = true
            return
        }
        scope.launch {
            try {
                var forced = force
                while (true) {
                    val startedFor = account.value
                    askTelegram(forced, startedFor)
                    val again = forceAgain.getAndUpdate { false }
                    if (!again && startedFor == account.value) break
                    forced = again
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                log.w(error) { "Live check failed" }
            } finally {
                mutableChecking.value = false
            }
        }
    }

    private suspend fun askTelegram(force: Boolean, startedFor: Int) {
        loadKnown()
        if (!awaitSignedIn()) return
        val chats = readChats() ?: return
        if (startedFor != account.value) return
        list.update { it.withChats(chats) }
        publish()
        val plan = list.value.plan(picked(), now(), force)
        // The ones on screen first, then the others, showing what was found after every few.
        for (batch in listOf(plan.first) + plan.rest.chunked(CHECK_BATCH)) {
            if (batch.isEmpty()) continue
            checkStates(batch)
            if (startedFor != account.value) return
            publish()
            // Kept as it goes: closing the app halfway does not start the check over next time.
            save(startedFor)
        }
        val entries = list.value.entries
        log.d { "Live check: ${plan.first.size + plan.rest.size} of ${entries.size} chats asked, ${entries.count { it.state == State.Live }} live" }
    }

    /** The viewer's channels and groups (main list, then archived, then picked ones), or null when Telegram did not answer. */
    private suspend fun readChats(): List<TelegramLiveList.Entry>? {
        val ids = LinkedHashSet<Long>()
        ids += TelegramLivePlatform.chatIds(archive = false, limit = 500) ?: return null
        ids += TelegramLivePlatform.chatIds(archive = true, limit = 500) ?: return null
        ids += picked()
        return ids.mapNotNull { id ->
            TelegramLivePlatform.chat(id)?.takeIf { it.isGroupOrChannel }
                ?.let { TelegramLiveList.Entry(id, it.title, it.isChannel) }
        }
    }

    /**
     * TDLib's chat list only says a channel has a broadcast on; the broadcast's id stays 0 until the channel's
     * full info is read. So for chats showing none, read the full info (a few at a time) and read the chat again.
     */
    private suspend fun checkStates(chatIds: List<Long>) = coroutineScope {
        val permits = Semaphore(4)
        chatIds.map { id ->
            async {
                permits.withPermit {
                    val chat = TelegramLivePlatform.chat(id)
                    val fullInfoRead = chat == null || chat.supergroupId == 0L || chat.groupCallId != 0 ||
                        TelegramLivePlatform.loadSupergroupFullInfo(chat.supergroupId)
                    // "Offline" counts only when the full info was read; an id that is known says enough without it.
                    val state = knownState(id)?.takeIf { fullInfoRead || it != State.Offline }
                    val now = now()
                    list.update { if (state != null) it.withState(id, state, now) else it.withoutAnswer(id, now) }
                }
            }
        }.awaitAll()
    }

    /** Telegram says a broadcast started or ended in [chatId]: the list follows without a new check. */
    internal fun onVideoChat(chatId: Long, groupCallId: Int) {
        if (list.value.entry(chatId) == null) return
        val startedFor = account.value
        scope.launch {
            val state = if (groupCallId == 0) State.Offline else knownState(chatId) ?: return@launch
            if (startedFor != account.value || list.value.entry(chatId)?.state == state) return@launch
            list.update { it.withState(chatId, state, now()) }
            publish()
            save(startedFor)
        }
    }

    /** Shows what [list] holds now, and has Live TV read its Telegram group again when that changed. */
    private fun publish() {
        val picked = picked()
        val before = mutableKnown.getAndUpdate { shown ->
            list.value.entries
                .map { Channel(it.chatId, it.title, it.isChannel, it.state, it.chatId in picked) }
                .sortedWith(compareBy<Channel> { it.state != State.Live }.thenBy { !it.picked })
                .takeIf { it.isNotEmpty() || shown != null }
        }
        if (autoLive && before.orEmpty().filter(::isListed) != mutableKnown.value.orEmpty().filter(::isListed)) {
            mutableRevision.update { it + 1 }
        }
    }

    private fun isListed(channel: Channel) = channel.picked || channel.state == State.Live

    private fun save(startedFor: Int) {
        if (startedFor != account.value) return
        ShontiStorage.putString(KEY_KNOWN, list.value.toJson())
        // Disconnected in the meantime: nothing of that account stays.
        if (startedFor != account.value) ShontiStorage.putString(KEY_KNOWN, null)
    }

    /** What Live TV lists: picked channels, plus the viewer's live ones when [autoLive] is on. */
    suspend fun playlistChannels(): List<Channel> {
        if (!isShownInLiveTv) return emptyList()
        if (!autoLive) {
            // Live TV can load before Telegram finished signing in at app start.
            if (!awaitSignedIn()) return emptyList()
            return picked().mapNotNull { id ->
                val broadcast = runCatching { broadcast(id) }.getOrNull() ?: return@mapNotNull null
                Channel(id, broadcast.title, true, broadcast.state, true)
            }
        }
        // What is known comes at once; what the check finds makes Live TV read this again (see [publish]).
        loadKnown()
        refresh()
        return known.value.orEmpty().filter(::isListed)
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
