package com.nuvio.app.features.telegram.live

import com.nuvio.app.features.telegram.TelegramApiException
import com.nuvio.app.features.telegram.TelegramAuthState
import com.nuvio.app.features.telegram.TelegramClient
import com.nuvio.app.features.telegram.TelegramConfig
import com.nuvio.app.features.telegram.TelegramRepository
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.drinkless.tdlib.TdApi

internal actual object TelegramLivePlatform {
    actual fun isSupported(): Boolean = TelegramConfig.isConfigured && TelegramClient.isAvailable

    actual fun isSignedIn(): Boolean = TelegramRepository.isAuthenticated()

    actual fun hasSession(): Boolean = TelegramRepository.hasSession()

    actual val signedIn: Flow<Boolean> = TelegramClient.authState.map { it is TelegramAuthState.Ready }

    private suspend fun request(function: TdApi.Function<out TdApi.Object>, timeoutMs: Long = 15_000L): TdApi.Object? =
        runCatching { TelegramClient.sendRequest(function, timeoutMs) }.getOrNull()

    /** Like [request] but a TDLib error or a timeout throws [TgLiveException]. */
    private suspend fun strict(function: TdApi.Function<out TdApi.Object>, timeoutMs: Long): TdApi.Object =
        try {
            TelegramClient.sendRequest(function, timeoutMs) ?: throw TgLiveException("TIMEOUT")
        } catch (e: TelegramApiException) {
            throw TgLiveException(e.message.orEmpty())
        }

    actual suspend fun chatIds(archive: Boolean, limit: Int): List<Long>? {
        val list: TdApi.ChatList = if (archive) TdApi.ChatListArchive() else TdApi.ChatListMain()
        request(TdApi.LoadChats(list, limit))
        return (request(TdApi.GetChats(list, limit)) as? TdApi.Chats)?.chatIds?.toList()
    }

    actual suspend fun chat(chatId: Long): TgLiveChat? {
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return null
        val supergroup = chat.type as? TdApi.ChatTypeSupergroup
        return TgLiveChat(
            id = chat.id,
            title = chat.title.orEmpty(),
            isGroupOrChannel = supergroup != null || chat.type is TdApi.ChatTypeBasicGroup,
            isChannel = supergroup?.isChannel == true,
            supergroupId = supergroup?.supergroupId ?: 0L,
            groupCallId = chat.videoChat?.groupCallId ?: 0,
            photoFileId = (chat.photo?.big ?: chat.photo?.small)?.id ?: 0,
        )
    }

    actual suspend fun loadSupergroupFullInfo(supergroupId: Long): Boolean =
        request(TdApi.GetSupergroupFullInfo(supergroupId)) != null

    actual suspend fun groupCall(groupCallId: Int): TgLiveCall? {
        val call = request(TdApi.GetGroupCall(groupCallId)) as? TdApi.GroupCall ?: return null
        return TgLiveCall(call.isActive, call.isRtmpStream, call.scheduledStartDate)
    }

    actual suspend fun join(groupCallId: Int, audioSourceId: Int, payload: String, timeoutMs: Long): String {
        val params = TdApi.GroupCallJoinParameters(audioSourceId, payload, true, false)
        return (strict(TdApi.JoinVideoChat(groupCallId, null, params, ""), timeoutMs) as? TdApi.Text)?.text.orEmpty()
    }

    actual suspend fun streamTimeOffset(groupCallId: Int, timeoutMs: Long): Long? {
        val streams = strict(TdApi.GetGroupCallStreams(groupCallId), timeoutMs) as? TdApi.GroupCallStreams
        val video = streams?.streams?.firstOrNull { it.channelId == 1 } ?: streams?.streams?.firstOrNull()
        return video?.timeOffset
    }

    actual suspend fun streamSegment(groupCallId: Int, timeOffsetMs: Long, timeoutMs: Long): ByteArray {
        val data = strict(
            TdApi.GetGroupCallStreamSegment(groupCallId, timeOffsetMs, 0, 1, TdApi.GroupCallVideoQualityFull()),
            timeoutMs,
        ) as? TdApi.Data ?: throw TgLiveException("Live resynchronization required")
        return data.data
    }

    actual suspend fun leave(groupCallId: Int) {
        request(TdApi.LeaveGroupCall(groupCallId), 5_000L)
    }

    actual suspend fun downloadSmallFile(fileId: Int): ByteArray? {
        val file = request(TdApi.DownloadFile(fileId, 1, 0, 0, true), 30_000L) as? TdApi.File ?: return null
        val path = file.local?.path?.takeIf { file.local.isDownloadingCompleted && it.isNotBlank() } ?: return null
        return runCatching { File(path).readBytes() }.getOrNull()
    }
}
