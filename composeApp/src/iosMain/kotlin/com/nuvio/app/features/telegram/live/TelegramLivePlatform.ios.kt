package com.nuvio.app.features.telegram.live

import com.nuvio.app.features.telegram.TelegramApiException
import com.nuvio.app.features.telegram.TelegramAuthState
import com.nuvio.app.features.telegram.TelegramClient
import com.nuvio.app.features.telegram.TelegramConfig
import com.nuvio.app.features.telegram.TelegramRepository
import com.nuvio.app.features.telegram.asLong
import com.nuvio.app.features.telegram.obj
import com.nuvio.app.features.telegram.str
import com.nuvio.app.features.telegram.type
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** iPhone: the same TDLib calls as Android, over TDLib's JSON interface. */
internal actual object TelegramLivePlatform {
    actual fun isSupported(): Boolean = TelegramConfig.isConfigured && TelegramClient.isAvailable

    actual fun isSignedIn(): Boolean = TelegramRepository.isAuthenticated()

    actual fun hasSession(): Boolean = TelegramRepository.hasSession()

    actual val signedIn: Flow<Boolean> = TelegramClient.authState.map { it is TelegramAuthState.Ready }

    private suspend fun request(request: JsonObject, timeoutMs: Long = 15_000L): JsonObject? =
        runCatching { TelegramClient.sendRequest(request, timeoutMs) }.getOrNull()

    /** Like [request] but a TDLib error or a timeout throws [TgLiveException]. */
    private suspend fun strict(request: JsonObject, timeoutMs: Long): JsonObject =
        try {
            TelegramClient.sendRequest(request, timeoutMs) ?: throw TgLiveException("TIMEOUT")
        } catch (e: TelegramApiException) {
            throw TgLiveException(e.message.orEmpty())
        }

    private fun JsonObject.bool(key: String): Boolean = str(key) == "true"

    private fun chatList(archive: Boolean) = buildJsonObject {
        put("@type", if (archive) "chatListArchive" else "chatListMain")
    }

    actual suspend fun chatIds(archive: Boolean, limit: Int): List<Long>? {
        request(buildJsonObject { put("@type", "loadChats"); put("chat_list", chatList(archive)); put("limit", limit) })
        val chats = request(buildJsonObject { put("@type", "getChats"); put("chat_list", chatList(archive)); put("limit", limit) })
        return (chats?.get("chat_ids") as? JsonArray)?.mapNotNull { it.asLong() }
    }

    actual suspend fun chat(chatId: Long): TgLiveChat? {
        val chat = request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) }) ?: return null
        if (chat.type != "chat") return null
        val type = chat.obj("type")
        val isSupergroup = type?.type == "chatTypeSupergroup"
        val photo = chat.obj("photo")
        val photoFile = photo?.obj("big") ?: photo?.obj("small")
        return TgLiveChat(
            id = chat["id"].asLong() ?: chatId,
            title = chat.str("title").orEmpty(),
            isGroupOrChannel = isSupergroup || type?.type == "chatTypeBasicGroup",
            isChannel = isSupergroup && type?.bool("is_channel") == true,
            supergroupId = if (isSupergroup) type?.get("supergroup_id").asLong() ?: 0L else 0L,
            groupCallId = chat.obj("video_chat")?.get("group_call_id").asLong()?.toInt() ?: 0,
            photoFileId = photoFile?.get("id").asLong()?.toInt() ?: 0,
        )
    }

    actual suspend fun loadSupergroupFullInfo(supergroupId: Long): Boolean =
        request(buildJsonObject { put("@type", "getSupergroupFullInfo"); put("supergroup_id", supergroupId) }) != null

    actual suspend fun groupCall(groupCallId: Int): TgLiveCall? {
        val call = request(buildJsonObject { put("@type", "getGroupCall"); put("group_call_id", groupCallId) })
            ?.takeIf { it.type == "groupCall" } ?: return null
        return TgLiveCall(
            isActive = call.bool("is_active"),
            isRtmpStream = call.bool("is_rtmp_stream"),
            scheduledStartDate = call["scheduled_start_date"].asLong()?.toInt() ?: 0,
        )
    }

    actual suspend fun join(groupCallId: Int, audioSourceId: Int, payload: String, timeoutMs: Long): String {
        val answer = strict(buildJsonObject {
            put("@type", "joinVideoChat")
            put("group_call_id", groupCallId)
            put("participant_id", JsonNull)
            put("join_parameters", buildJsonObject {
                put("@type", "groupCallJoinParameters")
                put("audio_source_id", audioSourceId)
                put("payload", payload)
                put("is_muted", true)
                put("is_my_video_enabled", false)
            })
            put("invite_hash", "")
        }, timeoutMs)
        return answer.str("text").orEmpty()
    }

    actual suspend fun streamTimeOffset(groupCallId: Int, timeoutMs: Long): Long? {
        val answer = strict(buildJsonObject { put("@type", "getGroupCallStreams"); put("group_call_id", groupCallId) }, timeoutMs)
        val streams = (answer["streams"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val video = streams.firstOrNull { it["channel_id"].asLong() == 1L } ?: streams.firstOrNull()
        return video?.get("time_offset").asLong()
    }

    @OptIn(ExperimentalEncodingApi::class)
    actual suspend fun streamSegment(groupCallId: Int, timeOffsetMs: Long, timeoutMs: Long): ByteArray {
        val answer = strict(buildJsonObject {
            put("@type", "getGroupCallStreamSegment")
            put("group_call_id", groupCallId)
            put("time_offset", timeOffsetMs)
            put("scale", 0)
            put("channel_id", 1)
            put("video_quality", buildJsonObject { put("@type", "groupCallVideoQualityFull") })
        }, timeoutMs)
        val data = answer.str("data") ?: throw TgLiveException("Live resynchronization required")
        return runCatching { Base64.decode(data) }.getOrNull() ?: throw TgLiveException("Live resynchronization required")
    }

    actual suspend fun leave(groupCallId: Int) {
        request(buildJsonObject { put("@type", "leaveGroupCall"); put("group_call_id", groupCallId) }, 5_000L)
    }

    @OptIn(ExperimentalEncodingApi::class)
    actual suspend fun downloadSmallFile(fileId: Int): ByteArray? {
        val file = request(buildJsonObject {
            put("@type", "downloadFile"); put("file_id", fileId); put("priority", 1)
            put("offset", 0); put("limit", 0); put("synchronous", true)
        }, 30_000L) ?: return null
        if (file.obj("local")?.str("is_downloading_completed") != "true") return null
        val part = request(buildJsonObject {
            put("@type", "readFilePart"); put("file_id", fileId); put("offset", 0); put("count", 0)
        }) ?: return null
        return part.str("data")?.let { runCatching { Base64.decode(it) }.getOrNull() }
    }
}
