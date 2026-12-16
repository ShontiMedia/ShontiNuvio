package com.nuvio.tv.reshaped.livetv

import android.content.Context
import android.content.SharedPreferences

/**
 * ShontiNuvio: where a viewer stopped in a past programme (catch-up), so opening it again offers
 * "continue from 23:10" or "from the start" (an idea from Myko). Kept per channel and programme
 * start as the wall-clock moment reached, so it works whatever replay link the provider hands out.
 * A programme watched to its last two minutes is forgotten; entries older than the longest
 * catch-up window go too.
 */
object LiveTvReplayResume {
    private const val PREFS = "live_tv_replay_resume"
    private const val MAX_ENTRIES = 60
    private const val KEEP_MS = 15L * 24 * 60 * 60 * 1000
    /** Less than this into the programme is no reason to ask. */
    const val MIN_OFFER_MS = 60_000L
    /** This near the end counts as watched. */
    const val END_MARGIN_MS = 120_000L
    /** How often the position is written while a replay plays. */
    private const val SAVE_EVERY_MS = 10_000L

    @Volatile private var prefs: SharedPreferences? = null
    private var lastSavedKey: String? = null
    private var lastSavedAt = 0L

    private fun prefs(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }

    private fun key(guideKey: String, programme: LiveTvProgramme) = "$guideKey|${programme.startEpochMs}"

    /** The moment reached in [programme] on [guideKey] worth offering to continue from, or null. */
    fun offerFor(context: Context, guideKey: String, programme: LiveTvProgramme): Long? {
        val at = runCatching { prefs(context).getLong(key(guideKey, programme), 0L) }.getOrDefault(0L)
        if (at <= 0L) return null
        return at.takeIf { it - programme.startEpochMs >= MIN_OFFER_MS && it < programme.stopEpochMs - END_MARGIN_MS }
    }

    /** Records that [programme] on [guideKey] has played up to the wall-clock moment [atMs]. */
    fun save(context: Context, guideKey: String, programme: LiveTvProgramme, atMs: Long) {
        if (guideKey.isBlank()) return
        val key = key(guideKey, programme)
        val prefs = prefs(context)
        if (atMs >= programme.stopEpochMs - END_MARGIN_MS) {
            if (prefs.contains(key)) prefs.edit().remove(key).apply()
            return
        }
        if (atMs - programme.startEpochMs < MIN_OFFER_MS) return
        val now = System.currentTimeMillis()
        if (key == lastSavedKey && now - lastSavedAt < SAVE_EVERY_MS) return
        lastSavedKey = key
        lastSavedAt = now
        val editor = prefs.edit().putLong(key, atMs)
        // Old and surplus entries go: a programme older than any catch-up window can't replay anyway.
        val all = prefs.all.filterValues { it is Long }.mapValues { it.value as Long }
        val stale = all.filter { (k, _) -> (k.substringAfterLast('|').toLongOrNull() ?: 0L) < now - KEEP_MS }.keys
        stale.forEach(editor::remove)
        val live = all.keys - stale
        if (live.size > MAX_ENTRIES) {
            live.sortedBy { it.substringAfterLast('|').toLongOrNull() ?: 0L }
                .take(live.size - MAX_ENTRIES)
                .forEach(editor::remove)
        }
        editor.apply()
    }

    /** "mm:ss" or "h:mm:ss" from the programme's start to [atMs]. */
    fun formatOffset(programme: LiveTvProgramme, atMs: Long): String {
        val total = ((atMs - programme.startEpochMs).coerceAtLeast(0L) / 1000L)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
