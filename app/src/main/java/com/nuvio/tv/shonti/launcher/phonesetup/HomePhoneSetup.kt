package com.nuvio.tv.shonti.launcher.phonesetup

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.nuvio.tv.reshaped.net.LanAddress
import com.nuvio.tv.shonti.launcher.ShontiLauncher
import fi.iki.elonen.NanoHTTPD
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turning on the Home button from a phone, without a computer. The TV shows a QR code; the phone page follows the
 * person through the TV's debugging switches, takes the six digits the TV shows, and ShontiNuvio then runs the
 * commands on this TV itself.
 *
 * Only runs when the person opens it. The address carries a random [Server.token] that is in the QR code, so only
 * someone who sees the TV can use it. It must keep answering while the TV's own settings are in front, so a
 * foreground service ([HomePhoneSetupService]) holds the process; it closes by itself when nobody uses it.
 */
internal object HomePhoneSetup {
    sealed interface State {
        data object Waiting : State
        data object Working : State
        data object Done : State
        data class Failed(val problem: HomeSetupProblem) : State
    }

    private const val TAG = "HomePhoneSetup"
    /** Next to the other phone pages (8110+ Live TV, 8120+ value entry). */
    private const val START_PORT = 8140
    private const val PORTS = 10
    private const val RUN_TIMEOUT_MS = 110_000L
    private const val IDLE_TIMEOUT_MS = 10 * 60_000L
    /** The phone still reads the result after the TV's window closed. */
    private const val RESULT_GRACE_MS = 8_000L
    /** Android crashes an app that stops a foreground service before it got to start. */
    private const val SERVICE_GRACE_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gson = Gson()
    private val stateFlow = MutableStateFlow<State>(State.Waiting)
    val state: StateFlow<State> = stateFlow.asStateFlow()

    private var server: Server? = null
    private var watcher: TvAdbWatcher? = null
    private var idleJob: Job? = null
    private var closeJob: Job? = null
    @Volatile private var lastRequestAt = 0L

    /** False where this build cannot talk to the TV's debugging. */
    fun available(context: Context): Boolean = HomeSetupAdbFactory.create(context) != null

    /** Starts the phone page (or keeps the running one) and returns its address; null without a home network. */
    @Synchronized
    fun start(context: Context): String? {
        val app = context.applicationContext
        val ip = LanAddress.get(app) ?: return null
        closeJob?.cancel()
        closeJob = null
        lastRequestAt = System.currentTimeMillis()
        server?.let { return it.url(ip) }
        if (stateFlow.value != State.Working) stateFlow.value = State.Waiting
        // [context] and not the application's: it carries the language chosen in the app.
        val page = HomePhoneSetupPage.html(context)
        val started = (START_PORT until START_PORT + PORTS).firstNotNullOfOrNull { port ->
            Server(port, app, page).takeIf { candidate ->
                runCatching { candidate.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true) }.isSuccess
            }
        } ?: return null
        server = started
        watcher = if (TvDebugging.pairsWithCode) TvAdbWatcher(app).also { it.start() } else null
        HomePhoneSetupService.start(app)
        idleJob = scope.launch {
            // Once the Home button is on, ShontiNuvio comes to the front and the window is gone: nothing left to serve.
            while (stateFlow.value != State.Done &&
                (stateFlow.value == State.Working || System.currentTimeMillis() - lastRequestAt < IDLE_TIMEOUT_MS)
            ) delay(5_000)
            if (stateFlow.value == State.Done) delay(RESULT_GRACE_MS)
            close(app)
        }
        return started.url(ip)
    }

    /** The TV's window closed: finish what is running, let the phone read the result, then close. */
    @Synchronized
    fun stop(context: Context) {
        if (server == null || closeJob != null) return
        val app = context.applicationContext
        closeJob = scope.launch {
            if (stateFlow.value == State.Working) {
                withTimeoutOrNull(RUN_TIMEOUT_MS) { stateFlow.first { it != State.Working } }
            }
            delay(if (stateFlow.value == State.Waiting) SERVICE_GRACE_MS else RESULT_GRACE_MS)
            close(app)
        }
    }

    @Synchronized
    private fun close(app: Context) {
        runCatching { server?.stop() }
        server = null
        watcher?.stop()
        watcher = null
        HomePhoneSetupService.stop(app)
        val jobs = listOfNotNull(idleJob, closeJob)
        idleJob = null
        closeJob = null
        jobs.forEach { it.cancel() }
    }

    /** False when a run is already going. */
    @Synchronized
    private fun run(app: Context, code: String?): Boolean {
        if (stateFlow.value == State.Working) return false
        val adb = HomeSetupAdbFactory.create(app) ?: return false
        stateFlow.value = State.Working
        val port = watcher?.pairingPort
        scope.launch {
            stateFlow.value = try {
                withTimeout(RUN_TIMEOUT_MS) {
                    runInterruptible(Dispatchers.IO) { adb.enableHomeButton(port, code) }
                }
                // Proof, not just "the command ran": Android has started our service.
                val running = withTimeoutOrNull(10_000) { ShontiLauncher.operational.first { it } } == true
                if (running || ShontiLauncher.isDefaultHome(app)) State.Done else State.Failed(HomeSetupProblem.NOT_RUNNING)
            } catch (e: TimeoutCancellationException) {
                State.Failed(if (code == null) HomeSetupProblem.NOT_ALLOWED else HomeSetupProblem.NO_DEBUGGING)
            } catch (e: HomeSetupException) {
                Log.w(TAG, "Phone setup failed: ${e.problem}", e.cause)
                State.Failed(e.problem)
            } catch (e: Throwable) {
                Log.w(TAG, "Phone setup failed", e)
                State.Failed(HomeSetupProblem.REFUSED)
            }
        }
        return true
    }

    private fun status(app: Context): Map<String, Any?> {
        val network = TvDebugging.networkOpen()
        val wireless = TvDebugging.pairsWithCode
        val on = network || (wireless && (TvDebugging.wirelessOn(app) || watcher?.wirelessSeen == true || watcher?.pairingPort != null))
        val current = stateFlow.value
        return mapOf(
            "developer" to (on || TvDebugging.developerOptionsOn(app)),
            "debugging" to on,
            "needsCode" to (wireless && !network),
            "window" to (watcher?.pairingPort != null),
            "state" to when (current) {
                State.Waiting -> "waiting"
                State.Working -> "working"
                State.Done -> "done"
                is State.Failed -> "failed"
            },
            "problem" to (current as? State.Failed)?.problem?.id,
        )
    }

    private class Server(port: Int, private val app: Context, private val page: String) : NanoHTTPD(port) {
        private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        fun url(ip: String) = "http://$ip:$listeningPort/$token/"

        override fun serve(session: IHTTPSession): Response {
            if (!session.uri.startsWith("/$token/")) return plain(Response.Status.FORBIDDEN)
            lastRequestAt = System.currentTimeMillis()
            return when (session.uri.removePrefix("/$token/") to session.method) {
                "" to Method.GET -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page)
                "status" to Method.GET -> json()
                "run" to Method.POST -> handleRun(session)
                else -> plain(Response.Status.NOT_FOUND)
            }
        }

        private fun handleRun(session: IHTTPSession): Response {
            // A page from another site may post here: its Origin then differs from our Host.
            val origin = session.headers["origin"]
            val host = session.headers["host"]
            if (origin != null && (host == null || !origin.equals("http://$host", ignoreCase = true))) return plain(Response.Status.FORBIDDEN)
            val length = session.headers["content-length"]?.toIntOrNull() ?: 0
            if (length !in 0..64) return plain(Response.Status.BAD_REQUEST)
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = session.inputStream.read(bytes, read, length - read)
                if (n < 0) break
                read += n
            }
            val code = String(bytes, 0, read, Charsets.UTF_8).trim().ifEmpty { null }
            if (code != null && !HomeSetupCommands.isPairingCode(code)) return plain(Response.Status.BAD_REQUEST)
            return if (run(app, code)) json() else plain(Response.Status.CONFLICT)
        }

        private fun json() = newFixedLengthResponse(Response.Status.OK, "application/json", gson.toJson(status(app)))
            .apply { addHeader("Cache-Control", "no-store") }

        private fun plain(status: Response.Status) =
            newFixedLengthResponse(status, MIME_PLAINTEXT, status.description).apply { closeConnection(true) }
    }
}
