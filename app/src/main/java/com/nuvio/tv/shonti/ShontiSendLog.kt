package com.nuvio.tv.shonti

import android.content.Context
import android.os.Build
import android.os.Process
import com.nuvio.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * ShontiNuvio: "send log to support" (owner pick 2026-12-12, idea from Cha1m's app). Reads this app's own recent
 * log lines (logcat of our process only), removes anything private, and sends it to
 * shonti-nuvio.dev/api/public/app/log, which answers with a 6-digit code. The user gives that code in the support
 * group and we open the log on the admin page. Nothing is sent until the user presses the button.
 *
 * Removed before sending: every web address is cut to its host (add-on and debrid addresses carry personal tokens),
 * long tokens / keys, e-mail addresses and phone-like numbers.
 */
object ShontiSendLog {
    private const val URL_LOG = "https://shonti-nuvio.dev/api/public/app/log"
    private const val MAX_LINES = 4000
    private const val MAX_CHARS = 450_000

    sealed interface Result {
        data class Sent(val code: String) : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun send(context: Context, platform: String = "tv"): Result = withContext(Dispatchers.IO) {
        val log = runCatching { readOwnLog() }.getOrElse { "(log could not be read: ${it.javaClass.simpleName})" }
        val body = JSONObject()
            .put("platform", platform)
            .put("version", BuildConfig.VERSION_NAME)
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
            .put("log", redact(log).takeLast(MAX_CHARS))
            .toString()
        val conn = (URL(URL_LOG).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val code = runCatching { JSONObject(text).optString("code") }.getOrNull().orEmpty()
            if (status in 200..299 && code.isNotBlank()) Result.Sent(code)
            else Result.Failed(runCatching { JSONObject(text).optString("reason") }.getOrNull().orEmpty().ifBlank { "HTTP $status" })
        } catch (e: Exception) {
            Result.Failed(e.javaClass.simpleName)
        } finally {
            conn.disconnect()
        }
    }

    private fun readOwnLog(): String {
        val cmd = arrayOf("logcat", "-d", "-v", "time", "-t", MAX_LINES.toString(), "--pid=${Process.myPid()}")
        val process = Runtime.getRuntime().exec(cmd)
        return try {
            process.inputStream.bufferedReader().use { it.readText() }
        } finally {
            process.destroy()
        }
    }

    private val urlRegex = Regex("""(?i)\b(?:https?|wss?|rtmp|magnet|stremio)://([^/\s?#"'<>]+)[^\s"'<>]*""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val tokenRegex = Regex("""[A-Za-z0-9_\-+/=]{32,}""")
    private val keyValueRegex = Regex("""(?i)\b(api[_-]?key|apikey|token|password|passwd|secret|auth|authorization|bearer|key)\b(\s*[:=]\s*|\s+)([^\s,;&"']+)""")
    private val phoneRegex = Regex("""\+?\d[\d\- ]{8,}\d""")

    /** The log with addresses cut to their host and keys, tokens, e-mails and phone numbers removed. */
    fun redact(text: String): String = text
        .replace(urlRegex) { "<${it.groupValues[1].substringAfter('@')}>" }
        .replace(emailRegex, "<email>")
        .replace(keyValueRegex) { "${it.groupValues[1]}${it.groupValues[2]}<hidden>" }
        .replace(tokenRegex, "<token>")
        .replace(phoneRegex, "<number>")
}
