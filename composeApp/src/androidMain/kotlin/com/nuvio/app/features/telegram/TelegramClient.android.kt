package com.nuvio.app.features.telegram

import android.content.Context
import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.NetworkReturn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TelegramApiException(message: String) : Exception(message)

object TelegramClient {
    private val log = Logger.withTag("TelegramClient")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Idle)
    val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _signInError = MutableStateFlow<String?>(null)
    /** Telegram's refusal of the number, code or password just sent, while its form is still open; null when there is none. */
    val signInError: StateFlow<String?> = _signInError.asStateFlow()

    @Volatile private var client: Client? = null
    /** Updates of an older client, still closing, must not touch the state of the one in use. */
    @Volatile private var generation = 0
    @Volatile private var reopenWhenClosed = false
    private val parametersInFlight = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var parametersAccepted = false
    private var appContext: Context? = null
    private val watchingNetwork = java.util.concurrent.atomic.AtomicBoolean(false)

    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("tdjni")
            // ShontiNuvio: TDLib logs at debug level by default, hundreds of logcat lines a second.
            // Keep errors and warnings only, like the TV and iPhone apps.
            runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
                .onFailure { log.w { "TDLib log level not set: ${it.message}" } }
            true
        } catch (e: Throwable) {
            log.w { "TDLib native library not available: ${e.message}" }
            false
        }
    }

    fun initialize(context: Context) {
        appContext = context.applicationContext
        watchNetwork(context.applicationContext)
        if (client != null) return
        scope.launch { open() }
    }

    @Synchronized
    private fun open() {
        if (client != null) return
        if (!isAvailable) {
            _authState.value = TelegramAuthState.Error("TDLib native library unavailable")
            return
        }
        moveTo(TelegramAuthState.Initializing)
        try {
            val opened = ++generation
            parametersInFlight.set(0)
            parametersAccepted = false
            client = Client.create(
                { update -> if (opened == generation) handleUpdate(update) },
                { e -> log.e(e) { "TDLib update exception" } },
                { e -> log.e(e) { "TDLib default exception" } }
            )
            sendTdlibParameters()
        } catch (e: Throwable) {
            log.e(e) { "TDLib Client.create failed" }
            moveTo(TelegramAuthState.Error("TDLib initialization failed: ${e.message}"))
        }
    }

    private fun moveTo(state: TelegramAuthState) {
        _signInError.value = null
        _authState.value = state
    }

    /**
     * Sends one step of the sign-in. TDLib's Java client drops the answer of a request sent without a handler, so a
     * refusal ("wrong password", "wait 10 minutes") used to leave the viewer with a window that says nothing.
     * [onForm]: the viewer typed something, so the form stays open with the refusal under it.
     */
    private fun signInStep(function: TdApi.Function<out TdApi.Object>, onForm: Boolean) {
        val c = client ?: return
        val sentAt = _authState.value
        _signInError.value = null
        c.send(function) { result ->
            // An old refusal never covers a sign-in that moved on.
            if (result is TdApi.Error && c === client && _authState.value == sentAt) {
                log.w { "Sign-in step refused: ${result.code} ${result.message}" }
                if (onForm) _signInError.value = result.message
                else moveTo(TelegramAuthState.Error(result.message))
            }
        }
    }

    /** A new attempt after an error or a long silence: closes the client (never signs out) and opens it again. */
    @Synchronized
    fun retry() {
        val c = client
        if (c == null) {
            appContext?.let { initialize(it) }
            return
        }
        moveTo(TelegramAuthState.Initializing)
        if (reopenWhenClosed) return
        reopenWhenClosed = true
        c.send(TdApi.Close(), null)
    }

    /** The client ended by itself (signed out from another device) or on [retry]: it can't be used again. */
    @Synchronized
    private fun onClosed() {
        client = null
        if (reopenWhenClosed) {
            reopenWhenClosed = false
            scope.launch { open() }
        } else {
            moveTo(TelegramAuthState.Idle)
        }
    }

    /**
     * ShontiNuvio: TDLib finds out by itself that its connections died only after a long wait. Telling it about the
     * network, also when the type is the same, makes it open them again at once.
     */
    private fun watchNetwork(context: Context) {
        if (!watchingNetwork.compareAndSet(false, true)) return
        NetworkReturn.start(context)
        scope.launch {
            NetworkReturn.count.drop(1).collect {
                val type = if (NetworkReturn.isUnmetered(context)) TdApi.NetworkTypeWiFi() else TdApi.NetworkTypeMobile()
                log.d { "Network is back, reopening Telegram connections" }
                client?.send(TdApi.SetNetworkType(type), null)
            }
        }
    }

    private fun sendTdlibParameters() {
        val ctx = appContext ?: return
        val dbDir = File(ctx.filesDir, "tdlib").absolutePath
        val filesDir = File(ctx.filesDir, "tdlib_files").absolutePath
        val c = client ?: return
        parametersInFlight.incrementAndGet()
        c.send(TdApi.SetTdlibParameters().also { p ->
            p.apiId = TelegramConfig.API_ID
            p.apiHash = TelegramConfig.API_HASH
            p.databaseDirectory = dbDir
            p.filesDirectory = filesDir
            p.useMessageDatabase = false
            p.useSecretChats = false
            p.systemLanguageCode = "en"
            p.deviceModel = "Android"
            p.applicationVersion = "1.0"
        }) { result ->
            if (c !== client) return@send
            // Sent twice (at once, and when TDLib asks): the second is refused when the first was accepted.
            if (result !is TdApi.Error) parametersAccepted = true
            val left = parametersInFlight.decrementAndGet()
            if (result is TdApi.Error && left <= 0 && !parametersAccepted &&
                _authState.value is TelegramAuthState.Initializing && !reopenWhenClosed
            ) {
                moveTo(TelegramAuthState.Error(result.message))
            }
        }
    }

    private fun handleUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuthState(obj.authorizationState)
            is TdApi.UpdateChatVideoChat ->
                com.nuvio.app.features.telegram.live.TelegramLive.onVideoChat(obj.chatId, obj.videoChat?.groupCallId ?: 0)
        }
    }

    private fun handleAuthState(state: TdApi.AuthorizationState) {
        log.d { "AuthorizationState -> ${state::class.simpleName}" }
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> sendTdlibParameters()
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                moveTo(TelegramAuthState.WaitPhone)
            }
            is TdApi.AuthorizationStateWaitCode -> {
                val len = when (val t = state.codeInfo.type) {
                    is TdApi.AuthenticationCodeTypeTelegramMessage -> t.length
                    is TdApi.AuthenticationCodeTypeSms -> t.length
                    else -> 5
                }
                moveTo(TelegramAuthState.WaitCode(len))
            }
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
                moveTo(TelegramAuthState.WaitQr(state.link))
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                moveTo(TelegramAuthState.WaitPassword)
            }
            is TdApi.AuthorizationStateReady -> {
                scope.launch {
                    val user = runCatching { sendRequest(TdApi.GetMe()) }.getOrNull() as? TdApi.User
                    appContext?.let { ctx ->
                        File(ctx.filesDir, "tdlib_session_ok").createNewFile()
                    }
                    moveTo(
                        TelegramAuthState.Ready(
                            firstName = user?.firstName ?: "",
                            userId = user?.id ?: 0L
                        )
                    )
                }
            }
            is TdApi.AuthorizationStateClosing -> if (!reopenWhenClosed) moveTo(TelegramAuthState.Idle)
            is TdApi.AuthorizationStateClosed -> onClosed()
            else -> {}
        }
    }

    fun requestQrCode() {
        signInStep(TdApi.RequestQrCodeAuthentication(LongArray(0)), onForm = false)
    }

    fun submitPhone(phone: String) {
        signInStep(TdApi.SetAuthenticationPhoneNumber(phone, null), onForm = true)
    }

    fun submitCode(code: String) {
        signInStep(TdApi.CheckAuthenticationCode(code), onForm = true)
    }

    fun submitPassword(password: String) {
        signInStep(TdApi.CheckAuthenticationPassword(password), onForm = true)
    }

    suspend fun sendRequest(
        function: TdApi.Function<out TdApi.Object>,
        timeoutMs: Long = 10_000L
    ): TdApi.Object? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val c = client
            if (c == null) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            c.send(function) { result ->
                if (cont.isActive) {
                    if (result is TdApi.Error) cont.resumeWithException(TelegramApiException(result.message))
                    else cont.resume(result)
                }
            }
        }
    }

    @Synchronized
    fun reset() {
        client?.send(TdApi.Close(), null)
        client = null
        reopenWhenClosed = false
        generation++
        moveTo(TelegramAuthState.Idle)
    }
}
