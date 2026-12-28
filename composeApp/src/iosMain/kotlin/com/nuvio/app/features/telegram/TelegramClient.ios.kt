package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import platform.Foundation.NSLock
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TelegramApiException(message: String) : Exception(message)

/** iOS TDLib client over the JSON interface; mirrors the Android TelegramClient (typed TdApi) behaviour. */
object TelegramClient {
    private val log = Logger.withTag("TelegramClient")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Idle)
    val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _signInError = MutableStateFlow<String?>(null)
    /** Telegram's refusal of the number, code or password just sent, while its form is still open; null when there is none. */
    val signInError: StateFlow<String?> = _signInError.asStateFlow()

    private var clientId: Int? = null
    private var reopenWhenClosed = false
    private var receiveJob: Job? = null
    private var baseDir: String = ""
    private var networkMonitor: nw_path_monitor_t = null

    private val lock = NSLock()
    private var nextExtra = 1L
    private val pending = mutableMapOf<String, CancellableContinuation<JsonObject>>()

    val isAvailable: Boolean get() = TelegramNativeRegistry.bridge != null

    fun initialize(baseDirectory: String) {
        baseDir = baseDirectory
        watchNetwork()
        if (clientId != null) return
        val bridge = TelegramNativeRegistry.bridge
        if (bridge == null) {
            _authState.value = TelegramAuthState.Error("TDLib unavailable")
            return
        }
        moveTo(TelegramAuthState.Initializing)
        try {
            bridge.executeRequest("""{"@type":"setLogVerbosityLevel","new_verbosity_level":1}""")
            val id = bridge.createClientId()
            clientId = id
            startReceiving()
            send(buildJsonObject { put("@type", "getOption"); put("name", "version") })
        } catch (e: Throwable) {
            log.e(e) { "TDLib client create failed" }
            _authState.value = TelegramAuthState.Error("TDLib initialization failed: ${e.message}")
        }
    }

    /**
     * ShontiNuvio: TDLib finds out by itself that its connections died only after a long wait. Telling it about the
     * network, also when the type is the same, makes it open them again at once.
     */
    private fun watchNetwork() {
        if (networkMonitor != null) return
        var wasOnline = true
        var wasExpensive: Boolean? = null
        networkMonitor = nw_path_monitor_create().also { monitor ->
            nw_path_monitor_set_update_handler(monitor) { path ->
                val online = nw_path_get_status(path) == nw_path_status_satisfied
                val expensive = nw_path_is_expensive(path)
                // The first report is the network there is now, not a return.
                val moved = online && (!wasOnline || (wasExpensive != null && wasExpensive != expensive))
                wasOnline = online
                if (online) wasExpensive = expensive
                if (moved) {
                    val type = if (expensive) "networkTypeMobile" else "networkTypeWiFi"
                    log.d { "Network is back, reopening Telegram connections" }
                    send(buildJsonObject {
                        put("@type", "setNetworkType"); put("type", buildJsonObject { put("@type", type) })
                    })
                }
            }
            nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
            nw_path_monitor_start(monitor)
        }
    }

    private fun startReceiving() {
        if (receiveJob?.isActive == true) return
        receiveJob = scope.launch {
            val bridge = TelegramNativeRegistry.bridge ?: return@launch
            while (isActive) {
                val raw = runCatching { bridge.receiveResponse(1.0) }.getOrNull() ?: continue
                runCatching { handle(json.parseToJsonElement(raw).jsonObject) }
                    .onFailure { log.w(it) { "TDLib response parse failed" } }
            }
        }
    }

    private fun moveTo(state: TelegramAuthState) {
        _signInError.value = null
        _authState.value = state
    }

    /**
     * Sends one step of the sign-in and shows Telegram's refusal: under the form when the viewer typed something
     * ([onForm]), else as an error with another try. An old refusal never covers a sign-in that moved on.
     */
    private fun signInStep(request: JsonObject, onForm: Boolean) {
        val id = clientId ?: return
        val sentAt = _authState.value
        _signInError.value = null
        scope.launch {
            try {
                sendRequest(request)
            } catch (e: TelegramApiException) {
                if (clientId != id || _authState.value != sentAt || reopenWhenClosed) return@launch
                log.w { "Sign-in step refused: ${e.message}" }
                if (onForm) _signInError.value = e.message else moveTo(TelegramAuthState.Error(e.message.orEmpty()))
            }
        }
    }

    /** A new attempt after an error or a long silence: closes the client (never signs out) and opens it again. */
    fun retry() {
        if (clientId == null) {
            initialize(baseDir)
            return
        }
        moveTo(TelegramAuthState.Initializing)
        if (reopenWhenClosed) return
        reopenWhenClosed = true
        send(buildJsonObject { put("@type", "close") })
    }

    /** The client ended by itself (signed out from another device) or on [retry]: it can't be used again. */
    private fun onClosed() {
        clientId = null
        if (reopenWhenClosed) {
            reopenWhenClosed = false
            initialize(baseDir)
        } else {
            moveTo(TelegramAuthState.Idle)
        }
    }

    private fun handle(obj: JsonObject) {
        val extra = obj["@extra"]?.let { (it as? JsonPrimitive)?.content }
        if (extra != null) {
            lock.lock()
            val cont = try { pending.remove(extra) } finally { lock.unlock() }
            if (cont != null && cont.isActive) {
                if (obj.type == "error") cont.resumeWithException(TelegramApiException(obj.str("message") ?: "error"))
                else cont.resume(obj)
            }
            return
        }
        // Updates of an older client, still closing, must not touch the state of the one in use.
        val from = obj["@client_id"].asLong()?.toInt()
        if (from != null && from != clientId) return
        when (obj.type) {
            "updateAuthorizationState" -> (obj["authorization_state"] as? JsonObject)?.let(::handleAuthState)
            "updateChatVideoChat" -> obj["chat_id"].asLong()?.let { chatId ->
                val groupCallId = obj.obj("video_chat")?.get("group_call_id").asLong()?.toInt() ?: 0
                com.nuvio.app.features.telegram.live.TelegramLive.onVideoChat(chatId, groupCallId)
            }
        }
    }

    private fun handleAuthState(state: JsonObject) {
        log.d { "AuthorizationState -> ${state.type}" }
        when (state.type) {
            "authorizationStateWaitTdlibParameters" -> sendTdlibParameters()
            "authorizationStateWaitPhoneNumber" -> moveTo(TelegramAuthState.WaitPhone)
            "authorizationStateWaitCode" -> {
                val type = (state["code_info"] as? JsonObject)?.get("type") as? JsonObject
                val len = type?.str("length")?.toIntOrNull() ?: 5
                moveTo(TelegramAuthState.WaitCode(len))
            }
            "authorizationStateWaitOtherDeviceConfirmation" ->
                moveTo(TelegramAuthState.WaitQr(state.str("link").orEmpty()))
            "authorizationStateWaitPassword" -> moveTo(TelegramAuthState.WaitPassword)
            "authorizationStateReady" -> scope.launch {
                val me = runCatching { sendRequest(buildJsonObject { put("@type", "getMe") }) }.getOrNull()
                TelegramRepository.markSessionOk()
                moveTo(
                    TelegramAuthState.Ready(
                        firstName = me?.str("first_name").orEmpty(),
                        userId = me?.str("id")?.toLongOrNull() ?: 0L,
                    )
                )
            }
            "authorizationStateClosing" -> if (!reopenWhenClosed) moveTo(TelegramAuthState.Idle)
            "authorizationStateClosed" -> onClosed()
        }
    }

    private fun sendTdlibParameters() {
        signInStep(buildJsonObject {
            put("@type", "setTdlibParameters")
            put("use_test_dc", false)
            put("database_directory", "$baseDir/tdlib")
            put("files_directory", "$baseDir/tdlib_files")
            put("database_encryption_key", "")
            put("use_file_database", false)
            put("use_chat_info_database", false)
            put("use_message_database", false)
            put("use_secret_chats", false)
            put("api_id", TelegramConfig.API_ID)
            put("api_hash", TelegramConfig.API_HASH)
            put("system_language_code", "en")
            put("device_model", "iOS")
            put("system_version", "")
            put("application_version", "1.0")
        }, onForm = false)
    }

    private fun send(request: JsonObject) {
        val id = clientId ?: return
        TelegramNativeRegistry.bridge?.sendRequest(id, request.toString())
    }

    fun requestQrCode() = signInStep(buildJsonObject {
        put("@type", "requestQrCodeAuthentication"); put("other_user_ids", JsonArray(emptyList()))
    }, onForm = false)

    fun submitPhone(phone: String) = signInStep(buildJsonObject {
        put("@type", "setAuthenticationPhoneNumber"); put("phone_number", phone); put("settings", JsonNull)
    }, onForm = true)

    fun submitCode(code: String) =
        signInStep(buildJsonObject { put("@type", "checkAuthenticationCode"); put("code", code) }, onForm = true)

    fun submitPassword(password: String) = signInStep(buildJsonObject {
        put("@type", "checkAuthenticationPassword"); put("password", password)
    }, onForm = true)

    /** Sends [request] and waits for its answer; null on timeout or when no client exists. Throws on a TDLib error. */
    suspend fun sendRequest(request: JsonObject, timeoutMs: Long = 10_000L): JsonObject? {
        val id = clientId ?: return null
        val bridge = TelegramNativeRegistry.bridge ?: return null
        lock.lock()
        val extra = try { (nextExtra++).toString() } finally { lock.unlock() }
        return try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    lock.lock()
                    try { pending[extra] = cont } finally { lock.unlock() }
                    bridge.sendRequest(id, JsonObject(request + ("@extra" to JsonPrimitive(extra))).toString())
                }
            }
        } finally {
            lock.lock()
            try { pending.remove(extra) } finally { lock.unlock() }
        }
    }

    fun reset() {
        send(buildJsonObject { put("@type", "close") })
        clientId = null
        reopenWhenClosed = false
        moveTo(TelegramAuthState.Idle)
    }
}

internal val JsonObject.type: String? get() = str("@type")

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonElement?.asLong(): Long? = (this as? JsonPrimitive)?.content?.toLongOrNull()
