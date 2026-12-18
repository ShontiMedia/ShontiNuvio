package com.nuvio.app.features.telegram

/**
 * ShontiNuvio (code review 2026-12-18): the byte range the local Telegram proxy answers, from a parsed `Range` header
 * (`bytes=start-end`, `bytes=start-`, or the suffix form `bytes=-N` = the last N bytes) and the file size.
 * Before this the end was not clamped to the file (wrong Content-Length / Content-Range), a suffix range was read as
 * "from byte 0" and a start past the end gave a negative length. Null = not satisfiable (answer 416).
 */
internal fun telegramByteRange(start: Long?, end: Long?, total: Long): Pair<Long, Long>? {
    if (total <= 0L) return null
    if (start == null) {
        if (end == null) return 0L to total - 1L
        if (end <= 0L) return null
        return maxOf(0L, total - end) to total - 1L
    }
    if (start < 0L || start >= total) return null
    val last = if (end == null || end >= total) total - 1L else end
    return if (last < start) null else start to last
}
