package com.nuvio.tv.data.trailer

/**
 * ShontiNuvio: which resolved trailer addresses may still be played. YouTube's addresses stop working after
 * some hours, while the app can stay open for days, so every place that keeps one asks here before reusing it.
 */
object TrailerLinks {
    private const val MAX_REJECTED = 200
    // A trailer started just before its address expires must still reach its end.
    private const val EXPIRY_MARGIN_MS = 10 * 60_000L
    private val EXPIRE = Regex("""[/?&]expire[/=](\d{9,11})(?!\d)""")

    private val rejected = LinkedHashSet<String>()

    /** The server refused this address (not a network problem): look the trailer up again next time. */
    fun markRejected(url: String) {
        synchronized(rejected) {
            rejected.add(url)
            if (rejected.size > MAX_REJECTED) rejected.remove(rejected.first())
        }
    }

    fun isUsable(url: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (synchronized(rejected) { url in rejected }) return false
        val expiresAtMs = EXPIRE.find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000) ?: return true
        return nowMs < expiresAtMs - EXPIRY_MARGIN_MS
    }
}
