package com.nuvio.app.features.telegram.live

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * ShontiNuvio: what is known about the viewer's Telegram channels and their broadcasts, kept between visits and app
 * starts so the screens open with it at once. Telegram has to be asked about every channel separately, which takes
 * minutes on an account with hundreds of them, so [plan] decides who is asked and in what order.
 *
 * Holds data only and never changes: every update is a new list. Same rules as the TV app's TelegramLiveList.
 */
@Serializable
internal data class TelegramLiveList(val entries: List<Entry> = emptyList()) {
    @Serializable
    data class Entry(
        val chatId: Long,
        val title: String,
        val isChannel: Boolean,
        val state: TelegramLive.State = TelegramLive.State.Offline,
        /** When Telegram last answered about this channel's broadcast; 0 when it never did. */
        val checkedAt: Long = 0L,
    ) {
        val isOn: Boolean get() = state == TelegramLive.State.Live || state == TelegramLive.State.Scheduled
    }

    /** The chats to ask Telegram about: [first] are the ones on screen, [rest] can take their time. */
    data class Plan(val first: List<Long>, val rest: List<Long>)

    fun entry(chatId: Long): Entry? = entries.firstOrNull { it.chatId == chatId }

    /** The viewer's chats now, in their Telegram order: new ones come in as offline, left ones go. */
    fun withChats(chats: List<Entry>): TelegramLiveList {
        val before = entries.associateBy { it.chatId }
        return TelegramLiveList(
            chats.distinctBy { it.chatId }.map { chat ->
                before[chat.chatId]?.copy(title = chat.title, isChannel = chat.isChannel) ?: chat
            },
        )
    }

    fun withState(chatId: Long, state: TelegramLive.State, nowMs: Long): TelegramLiveList =
        change(chatId) { it.copy(state = state, checkedAt = nowMs) }

    /**
     * Telegram did not answer about [chatId]: what was known stays, but a broadcast nobody could confirm for
     * [UNCONFIRMED_MS] is no longer shown.
     */
    fun withoutAnswer(chatId: Long, nowMs: Long): TelegramLiveList = change(chatId) { entry ->
        if (entry.isOn && nowMs - entry.checkedAt !in 0 until UNCONFIRMED_MS) {
            entry.copy(state = TelegramLive.State.Offline)
        } else {
            entry
        }
    }

    private fun change(chatId: Long, transform: (Entry) -> Entry) =
        TelegramLiveList(entries.map { if (it.chatId == chatId) transform(it) else it })

    /**
     * Picked and broadcasting channels are asked about first, then channels, then groups. A chat asked within the
     * last minute is left out, and so is one that was off within the last [OFF_FRESH_MS], unless the viewer asked
     * for a refresh ([force]).
     */
    fun plan(picked: Set<Long>, nowMs: Long, force: Boolean): Plan {
        fun due(entry: Entry, freshMs: Long) = nowMs - entry.checkedAt !in 0 until freshMs
        val (shown, others) = entries.partition { it.isOn || it.chatId in picked }
        return Plan(
            first = shown.filter { due(it, SHOWN_FRESH_MS) }.map { it.chatId },
            rest = others.filter { due(it, if (force) SHOWN_FRESH_MS else OFF_FRESH_MS) }
                .sortedByDescending { it.isChannel }
                .map { it.chatId },
        )
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SHOWN_FRESH_MS = 60_000L
        const val OFF_FRESH_MS = 10L * 60 * 1000
        const val UNCONFIRMED_MS = 60L * 60 * 1000
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** Reads what [toJson] wrote; null when it cannot be read. */
        fun fromJson(text: String): TelegramLiveList? =
            runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
