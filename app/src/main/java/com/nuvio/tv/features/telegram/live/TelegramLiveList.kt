package com.nuvio.tv.features.telegram.live

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * ShontiNuvio: what is known about the viewer's Telegram channels and their broadcasts, kept between visits and app
 * starts so the screens open with it at once. Telegram has to be asked about every channel separately, which takes
 * minutes on an account with hundreds of them, so [plan] decides who is asked and in what order.
 *
 * Holds data only (no Telegram, no Android); [TelegramLive] fills it. Safe to call from any thread.
 */
internal class TelegramLiveList {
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

    @Serializable
    private data class Saved(val entries: List<Entry> = emptyList())

    /** The chats to ask Telegram about: [first] are the ones on screen, [rest] can take their time. */
    data class Plan(val first: List<Long>, val rest: List<Long>)

    private val entries = LinkedHashMap<Long, Entry>()

    @Synchronized
    fun entries(): List<Entry> = entries.values.toList()

    @Synchronized
    fun entry(chatId: Long): Entry? = entries[chatId]

    /** The viewer's chats now, in their Telegram order: new ones come in as offline, left ones go. */
    @Synchronized
    fun setChats(chats: List<Entry>) {
        val before = HashMap(entries)
        entries.clear()
        chats.forEach { chat ->
            entries[chat.chatId] = before[chat.chatId]?.copy(title = chat.title, isChannel = chat.isChannel) ?: chat
        }
    }

    @Synchronized
    fun setState(chatId: Long, state: TelegramLive.State, nowMs: Long) {
        entries[chatId]?.let { entries[chatId] = it.copy(state = state, checkedAt = nowMs) }
    }

    /**
     * Telegram did not answer about [chatId]: what was known stays, but a broadcast nobody could confirm for
     * [UNCONFIRMED_MS] is no longer shown.
     */
    @Synchronized
    fun setUnanswered(chatId: Long, nowMs: Long) {
        val entry = entries[chatId] ?: return
        if (entry.isOn && nowMs - entry.checkedAt !in 0 until UNCONFIRMED_MS) {
            entries[chatId] = entry.copy(state = TelegramLive.State.Offline)
        }
    }

    /**
     * Picked and broadcasting channels are asked about first, then channels, then groups. A chat asked within the
     * last minute is left out, and so is one that was off within the last [OFF_FRESH_MS], unless the viewer asked
     * for a refresh ([force]).
     */
    @Synchronized
    fun plan(picked: Set<Long>, nowMs: Long, force: Boolean): Plan {
        fun due(entry: Entry, freshMs: Long) = nowMs - entry.checkedAt !in 0 until freshMs
        val (shown, others) = entries.values.partition { it.isOn || it.chatId in picked }
        return Plan(
            first = shown.filter { due(it, SHOWN_FRESH_MS) }.map { it.chatId },
            rest = others.filter { due(it, if (force) SHOWN_FRESH_MS else OFF_FRESH_MS) }
                .sortedByDescending { it.isChannel }
                .map { it.chatId },
        )
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun toJson(): String = json.encodeToString(Saved.serializer(), Saved(entries.values.toList()))

    /** Reads what [toJson] wrote; an unreadable file counts as nothing known. */
    @Synchronized
    fun readJson(text: String) {
        val saved = runCatching { json.decodeFromString(Saved.serializer(), text) }.getOrNull() ?: return
        entries.clear()
        saved.entries.forEach { entries[it.chatId] = it }
    }

    companion object {
        const val SHOWN_FRESH_MS = 60_000L
        const val OFF_FRESH_MS = 10L * 60 * 1000
        const val UNCONFIRMED_MS = 60L * 60 * 1000
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
