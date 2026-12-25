package com.nuvio.app.features.telegram

/**
 * ShontiNuvio: links to this device's own Telegram servers (file proxy and live broadcasts).
 *
 * A file link is http://127.0.0.1:PORT/file/ID?r=REMOTE&s=LAUNCH. ID is TDLib's file id, which is only good
 * for the launch that made it (no TDLib file database); REMOTE is the file's lasting remote id and LAUNCH
 * names the launch, so the proxy can find the file again when a saved link comes back after a restart.
 */
internal object TelegramLocalUrls {
    private val fileUrl = Regex("""^http://127\.0\.0\.1:(\d+)/file/(\d+)(\?.*)?$""")
    private val liveUrl = Regex("""^http://127\.0\.0\.1:(\d+)(/tglive/.+)$""")
    private val portPart = Regex("""^http://127\.0\.0\.1:\d+""")

    /** The Telegram file id of a file-proxy link, or null. */
    fun fileId(url: String): Int? = fileUrl.matchEntire(url)?.groupValues?.get(2)?.toIntOrNull()

    /** A file played from this device's own Telegram server: all its readers share one download. */
    fun isFile(url: String): Boolean = fileUrl.matches(url)

    /** The path of a live-broadcast link (/tglive/...), or null. */
    fun livePath(url: String): String? = liveUrl.matchEntire(url)?.groupValues?.get(2)

    /** The same local link on another port. */
    fun withPort(url: String, port: Int): String = portPart.replaceFirst(url, "http://127.0.0.1:$port")

    fun fileUrl(port: Int, fileId: Int, remoteId: String, launch: String): String {
        val base = "http://127.0.0.1:$port/file/$fileId"
        return if (remoteId.isBlank()) base else "$base?r=${encode(remoteId)}&s=$launch"
    }

    /** Remote file ids are URL-safe base64 already; this only guards odd characters. */
    private fun encode(value: String): String = buildString {
        value.forEach { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '~') append(ch)
            else ch.toString().encodeToByteArray().forEach { b -> append('%'); append(((b.toInt() and 0xff) + 0x100).toString(16).substring(1).uppercase()) }
        }
    }
}
