package com.nuvio.app.features.telegram.live

import kotlinx.coroutines.flow.Flow

/** A chat as Telegram live needs it. [groupCallId] is 0 when no broadcast is known. */
internal data class TgLiveChat(
    val id: Long,
    val title: String,
    /** A channel or a group (the only chats that broadcast). */
    val isGroupOrChannel: Boolean,
    val isChannel: Boolean,
    /** 0 for basic groups and private chats. */
    val supergroupId: Long,
    val groupCallId: Int,
    /** 0 when the chat has no photo. */
    val photoFileId: Int,
)

internal data class TgLiveCall(val isActive: Boolean, val isRtmpStream: Boolean, val scheduledStartDate: Int)

/** A TDLib error (its message, e.g. "GROUPCALL_JOIN_MISSING") or "TIMEOUT". */
internal class TgLiveException(val code: String) : Exception(code)

/**
 * ShontiNuvio: the TDLib calls Telegram live needs. Android goes through the typed TDLib Java API, iPhone through
 * TDLib's JSON interface; both use the viewer's own Telegram session (Settings > Telegram).
 */
internal expect object TelegramLivePlatform {
    /** This build has Telegram (TDLib present and an app id configured). */
    fun isSupported(): Boolean
    /** Signed in now. */
    fun isSignedIn(): Boolean
    /** A saved session exists (signs in by itself at app start). */
    fun hasSession(): Boolean
    /** Emits true/false as Telegram signs in and out. */
    val signedIn: Flow<Boolean>

    /** The chat ids of the main list ([archive] false) or the archive, after asking TDLib to load them; null without an answer. */
    suspend fun chatIds(archive: Boolean, limit: Int): List<Long>?
    suspend fun chat(chatId: Long): TgLiveChat?
    /** Reads a supergroup's full info, which makes TDLib learn the chat's broadcast id; false without an answer. */
    suspend fun loadSupergroupFullInfo(supergroupId: Long): Boolean
    suspend fun groupCall(groupCallId: Int): TgLiveCall?

    /** Joins the broadcast muted; returns TDLib's answer payload. Throws [TgLiveException]. */
    suspend fun join(groupCallId: Int, audioSourceId: Int, payload: String, timeoutMs: Long): String
    /** The video stream's current time offset (ms), or null when none. Throws [TgLiveException]. */
    suspend fun streamTimeOffset(groupCallId: Int, timeoutMs: Long): Long?
    /** One second of the broadcast at [timeOffsetMs], full video quality. Throws [TgLiveException]. */
    suspend fun streamSegment(groupCallId: Int, timeOffsetMs: Long, timeoutMs: Long): ByteArray
    suspend fun leave(groupCallId: Int)

    /** A small file (a chat photo), downloaded and read whole; null when unavailable. */
    suspend fun downloadSmallFile(fileId: Int): ByteArray?
}
