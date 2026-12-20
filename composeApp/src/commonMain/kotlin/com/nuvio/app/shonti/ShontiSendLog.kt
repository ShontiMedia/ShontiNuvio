package com.nuvio.app.shonti

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.getPlatform
import com.nuvio.app.isIos
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * ShontiNuvio: "send log to support" (owner pick 2026-12-12, same as the TV app). The app keeps its own latest log lines
 * in memory (Kermit, both Android and iPhone). On the button it removes anything private, sends them to
 * shonti-nuvio.dev/api/public/app/log and shows the 6-digit code to give in the support group.
 * Removed before sending: every web address is cut to its host, long tokens / keys, e-mails and phone-like numbers.
 */
internal object ShontiSendLog {
    private const val URL_LOG = "https://shonti-nuvio.dev/api/public/app/log"
    private const val MAX_LINES = 3_000

    private val lines = ArrayDeque<String>()
    private var installed = false

    private object Buffer : LogWriter() {
        override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
            // "2026-12-20T07:10:05Z" has no fraction on a whole second, so substring(11, 23) crashed the app (shonti.109).
            val time = kotlin.time.Clock.System.now().toString().substringAfter('T').removeSuffix("Z").take(12)
            val line = buildString {
                append(time).append(' ').append(severity.name.first()).append('/').append(tag).append(": ").append(message)
                throwable?.let { append(" | ").append(it::class.simpleName).append(": ").append(it.message) }
            }
            synchronizedAdd(line)
        }
    }

    private fun synchronizedAdd(line: String) {
        // Single writer in practice; a lost line under a race is acceptable for a support log.
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    /** Called once at app start: keeps the latest log lines in memory, next to the normal log output. */
    fun install() {
        if (installed) return
        installed = true
        runCatching { Logger.addLogWriter(Buffer) }
    }

    sealed interface Result {
        data class Sent(val code: String) : Result
        data object Failed : Result
    }

    suspend fun send(): Result = runCatching {
        val log = redact(lines.toList().joinToString("\n"))
        val body = buildJsonObject {
            put("platform", if (isIos) "ios" else "android")
            put("version", AppVersionConfig.VERSION_NAME)
            put("device", getPlatform().name.take(150))
            put("log", log.takeLast(450_000))
        }.toString()
        val r = httpRequestRaw(
            method = "POST",
            url = URL_LOG,
            headers = mapOf("Content-Type" to "application/json"),
            body = body,
        )
        val code = runCatching {
            Json.parseToJsonElement(r.body).jsonObject["code"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        if (r.status in 200..299 && !code.isNullOrBlank()) Result.Sent(code) else Result.Failed
    }.getOrDefault(Result.Failed)

    private val urlRegex = Regex("""(?i)\b(?:https?|wss?|rtmp|magnet|stremio)://([^/\s?#"'<>]+)[^\s"'<>]*""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val tokenRegex = Regex("""[A-Za-z0-9_\-+/=]{32,}""")
    private val keyValueRegex = Regex("""(?i)\b(api[_-]?key|apikey|token|password|passwd|secret|auth|authorization|bearer|key)\b(\s*[:=]\s*|\s+)([^\s,;&"']+)""")
    private val phoneRegex = Regex("""\+?\d[\d\- ]{8,}\d""")

    fun redact(text: String): String = text
        .replace(urlRegex) { "<${it.groupValues[1].substringAfter('@')}>" }
        .replace(emailRegex, "<email>")
        .replace(keyValueRegex) { "${it.groupValues[1]}${it.groupValues[2]}<hidden>" }
        .replace(tokenRegex, "<token>")
        .replace(phoneRegex, "<number>")
}
