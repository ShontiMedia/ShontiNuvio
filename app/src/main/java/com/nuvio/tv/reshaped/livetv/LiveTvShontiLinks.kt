package com.nuvio.tv.reshaped.livetv

import android.os.SystemClock
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * Shonti TV's own play links (`shonti-nuvio.dev/api/public/shonti-tv/play/<id>`), which answer with a redirect to the channel's
 * stream. The link has no file extension, so the player could not tell it is HLS: the first open spent a request probing it, and a
 * channel change (▲▼, no probe there) opened it as a plain file, failed, probed and rebuilt the whole player, seconds on every zap.
 * The Israeli channels (`il_…`) and the FAST ones (`fw:…`) are all HLS; a channel that is not still recovers through the player's
 * own retry (an HLS failure probes the real type).
 */
object LiveTvShontiLinks {
    private const val PLAY_PATH = "/api/public/shonti-tv/play/"
    private const val WARM_TTL_MS = 45_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmedAt = ConcurrentHashMap<String, Long>()

    /** The id of a Shonti TV play link, or null for any other link. */
    private fun playId(url: String?): String? {
        if (url == null) return null
        val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = parsed.host?.lowercase() ?: return null
        if (host != "shonti-nuvio.dev" && !host.endsWith(".shonti-nuvio.dev")) return null
        val path = parsed.rawPath ?: return null
        if (!path.startsWith(PLAY_PATH)) return null
        return java.net.URLDecoder.decode(path.removePrefix(PLAY_PATH), "UTF-8").takeIf(String::isNotBlank)
    }

    /** HLS for a Shonti TV play link of an Israeli or FAST channel; null when the link says nothing. */
    fun mimeTypeFor(url: String?): String? {
        val id = playId(url) ?: return null
        return if (id.startsWith("il_") || id.startsWith("fw:")) MimeTypes.APPLICATION_M3U8 else null
    }

    fun isHls(url: String?): Boolean = mimeTypeFor(url) == MimeTypes.APPLICATION_M3U8

    /**
     * Asks the site for the channels a zap is likely to land on next, so their stream is already looked up there (the lookup behind a
     * play link can take seconds when nobody watched the channel lately). One small request each, redirect not followed, at most
     * once per [WARM_TTL_MS] per channel; anything but a Shonti play link is left alone.
     */
    fun warm(urls: List<String>) {
        val now = SystemClock.elapsedRealtime()
        val due = urls.distinct().filter { url ->
            playId(url) != null && (warmedAt[url]?.let { now - it > WARM_TTL_MS } ?: true)
        }
        if (due.isEmpty()) return
        due.forEach { warmedAt[it] = now }
        if (warmedAt.size > 200) warmedAt.entries.removeIf { now - it.value > WARM_TTL_MS }
        scope.launch {
            val client = LiveTvHttp.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            for (url in due) {
                runCatching { client.newCall(Request.Builder().url(url).head().build()).execute().close() }
            }
        }
    }
}
