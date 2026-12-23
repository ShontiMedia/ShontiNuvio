package com.nuvio.app.features.livetv

import io.ktor.http.decodeURLPart
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * ShontiNuvio: how a provider lets a channel's past programmes be played again (catch-up). Ported
 * from the TV app (LiveTvCatchupLinks.kt): keep the two in step.
 */
data class LiveTvCatchup(
    val kind: Kind,
    /** How many days back the provider keeps. */
    val days: Int,
    /** The `catchup-source` template of an M3U channel. */
    val template: String? = null,
) {
    enum class Kind { Xtream, Default, Append, Shift, Flussonic }
}

/** The guide goes at most this far back, however long the provider keeps. */
internal const val LIVE_TV_ARCHIVE_MAX_DAYS = 7
private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
private const val MAX_CATCHUP_DAYS = 30

/** How far back the guide of a channel with this catch-up goes. */
internal val LiveTvCatchup.archiveMillis: Long
    get() = days.coerceIn(0, LIVE_TV_ARCHIVE_MAX_DAYS) * DAY_MILLIS

/** Whether [program] has started and the provider still keeps it, so it can be played from its start. */
internal fun LiveTvChannel.canReplay(program: LiveTvEpgProgram, nowMillis: Long): Boolean {
    val kept = catchup ?: return false
    return program.startMillis < nowMillis && nowMillis - program.startMillis <= kept.days * DAY_MILLIS
}

private val catchupAttributes = listOf("catchup", "catchup-type", "catchup-days", "catchup-source", "tvg-rec", "timeshift")

/** The catch-up attributes of an `#EXTINF` line, or of the `#EXTM3U` header (which speaks for every channel). */
internal fun readM3uCatchupAttributes(line: String): Map<String, String> {
    if (catchupAttributes.none { line.contains(it, ignoreCase = true) }) return emptyMap()
    return buildMap {
        catchupAttributes.forEach { key -> readWholeM3uAttribute(line, key)?.takeIf(String::isNotBlank)?.let { put(key, it) } }
    }
}

/** Reads `key="value"` where [key] is the whole name: "timeshift" must not be found inside "tvg-timeshift". */
private fun readWholeM3uAttribute(line: String, key: String): String? {
    val marker = "$key=\""
    var from = 0
    while (true) {
        val start = line.indexOf(marker, startIndex = from, ignoreCase = true)
        if (start < 0) return null
        val before = line.getOrNull(start - 1)
        if (before == null || before.isWhitespace() || before == '"' || before == ',') {
            val valueStart = start + marker.length
            val valueEnd = line.indexOf('"', startIndex = valueStart).takeIf { it >= 0 } ?: return null
            return line.substring(valueStart, valueEnd).trim()
        }
        from = start + marker.length
    }
}

/** A channel's catch-up from its own attributes, falling back on the playlist header's. */
internal fun m3uCatchup(entry: Map<String, String>, playlist: Map<String, String>): LiveTvCatchup? {
    if (entry.isEmpty() && playlist.isEmpty()) return null
    fun value(key: String): String? = entry[key] ?: playlist[key]
    val type = (value("catchup") ?: value("catchup-type"))?.lowercase()
    val days = (value("catchup-days") ?: value("tvg-rec") ?: value("timeshift"))?.toIntOrNull()
    val template = value("catchup-source")
    if (type == null && (days ?: 0) <= 0) return null
    if (type == "disabled" || type == "none" || type == "0" || days == 0) return null
    val kind = when (type) {
        null, "default", "1" -> if (template == null) LiveTvCatchup.Kind.Shift else LiveTvCatchup.Kind.Default
        "append" -> LiveTvCatchup.Kind.Append
        "shift", "timeshift" -> LiveTvCatchup.Kind.Shift
        "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> LiveTvCatchup.Kind.Flussonic
        "xc", "xtream" -> LiveTvCatchup.Kind.Xtream
        else -> if (template != null) LiveTvCatchup.Kind.Default else return null
    }
    if (kind == LiveTvCatchup.Kind.Append && template == null) return null
    return LiveTvCatchup(kind, (days ?: 1).coerceIn(1, MAX_CATCHUP_DAYS), template)
}

/** An Xtream panel's `tv_archive` / `tv_archive_duration`: written as 1, "1", true or a count of days. */
internal fun xtreamCatchup(archive: String?, duration: String?): LiveTvCatchup? {
    if (archive != "true" && (archive?.toDoubleOrNull() ?: 0.0) <= 0.0) return null
    return LiveTvCatchup(LiveTvCatchup.Kind.Xtream, duration?.toIntOrNull()?.coerceIn(1, MAX_CATCHUP_DAYS) ?: 1)
}

/** The login and stream an Xtream live link carries. */
internal data class XtreamLiveLink(
    val server: String,
    /** User and password as the link has them (percent-encoded). */
    val rawUser: String,
    val rawPassword: String,
    val streamId: String,
    val extension: String,
) {
    val username: String get() = runCatching { rawUser.decodeURLPart() }.getOrDefault(rawUser)
    val password: String get() = runCatching { rawPassword.decodeURLPart() }.getOrDefault(rawPassword)
}

/** Links to past programmes in the forms IPTV providers use. */
internal object LiveTvCatchupLinks {
    /** `http://host/live/user/pass/id.ext`, or without `/live`. */
    private val xtreamLive = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[A-Za-z0-9]+)?$""", RegexOption.IGNORE_CASE)

    fun xtreamLink(liveUrl: String): XtreamLiveLink? =
        xtreamLive.find(liveUrl.substringBefore('?'))?.destructured?.let { (server, user, password, id, extension) ->
            XtreamLiveLink(server, user, password, id, extension)
        }

    /** Whether [liveUrl] is a panel's own live link (".../live/user/pass/id.ts"), whatever list it came in. */
    fun isXtreamLiveLink(liveUrl: String): Boolean {
        val link = xtreamLink(liveUrl) ?: return false
        return liveUrl.startsWith("/live/", startIndex = link.server.length, ignoreCase = true)
    }

    /** Whether the replay is the panel's own /timeshift/ link, which is in its time zone and may come as HLS. */
    fun isXtreamReplay(liveUrl: String, catchup: LiveTvCatchup, xtreamPanel: Boolean): Boolean =
        (catchup.kind == LiveTvCatchup.Kind.Xtream || (catchup.kind == LiveTvCatchup.Kind.Shift && xtreamPanel)) &&
            xtreamLink(liveUrl) != null

    /** The link to what was on from [startMillis] to [stopMillis]; null when there is no such link. */
    fun link(
        liveUrl: String,
        catchup: LiveTvCatchup,
        startMillis: Long,
        stopMillis: Long,
        nowMillis: Long,
        panelZone: TimeZone,
        xtreamPanel: Boolean,
        hls: Boolean = false,
    ): String? {
        val start = startMillis / 1000
        val end = maxOf(stopMillis / 1000, start + 60)
        val now = nowMillis / 1000
        val template = catchup.template
        return when (catchup.kind) {
            LiveTvCatchup.Kind.Xtream -> xtream(liveUrl, startMillis, end - start, panelZone, hls)
            LiveTvCatchup.Kind.Append -> template?.let { liveUrl + fill(it, start, end, now) }
            LiveTvCatchup.Kind.Default -> when {
                template == null -> shift(liveUrl, start, now)
                template.startsWith("http://", ignoreCase = true) || template.startsWith("https://", ignoreCase = true) ->
                    fill(template, start, end, now)
                else -> liveUrl + fill(template, start, end, now)
            }
            // Xtream panels list "shift" in their M3U too, but only answer their own form.
            LiveTvCatchup.Kind.Shift ->
                (if (xtreamPanel) xtream(liveUrl, startMillis, end - start, panelZone, hls) else null) ?: shift(liveUrl, start, now)
            LiveTvCatchup.Kind.Flussonic -> flussonic(liveUrl, start, end - start)
        }
    }

    private fun xtream(liveUrl: String, startMillis: Long, durationSeconds: Long, zone: TimeZone, hls: Boolean): String? {
        val link = xtreamLink(liveUrl) ?: return null
        val extension = if (hls) ".m3u8" else link.extension.ifEmpty { ".ts" }
        val minutes = (durationSeconds + 59) / 60
        val at = DateParts.of(startMillis / 1000, zone)
        val time = "${at.year}-${at.month}-${at.day}:${at.hour}-${at.minute}"
        return "${link.server}/timeshift/${link.rawUser}/${link.rawPassword}/$minutes/$time/${link.streamId}$extension"
    }

    private fun shift(liveUrl: String, start: Long, now: Long): String =
        "$liveUrl${if ('?' in liveUrl) '&' else '?'}utc=$start&lutc=$now"

    private val flussonicLive = Regex("""^(https?://[^/]+)/([^?]*?)(?:/([^/?]*))?(\?.*)?$""", RegexOption.IGNORE_CASE)

    private fun flussonic(liveUrl: String, start: Long, duration: Long): String? {
        val match = flussonicLive.find(liveUrl) ?: return null
        val (host, stream, file, query) = match.destructured
        if (stream.isEmpty()) return null
        return if (file.isEmpty() || file.endsWith(".m3u8")) {
            val base = file.removeSuffix(".m3u8").ifEmpty { "index" }
            "$host/$stream/$base-$start-$duration.m3u8$query"
        } else {
            "$host/$stream/timeshift_abs-$start.ts$query"
        }
    }

    private val formatted = Regex("""\$?\{(utc|start|utcend|end|lutc|now|timestamp):([^\}]+)\}""")
    private val divided = Regex("""\$?\{(duration|offset):(\d+)\}""")
    private val plain = Regex("""\$?\{(utc|start|utcend|end|lutc|now|timestamp|duration|offset|Y|m|d|H|M|S)\}""")

    /**
     * Fills a `catchup-source` template: `{utc}`, `{lutc}`, `{utcend}`, `{duration}`, `{offset}` (also
     * written with a leading dollar sign), `{utc:Y-m-d H:M:S}` style dates (UTC) and `{Y}{m}{d}{H}{M}{S}` (the start, local time).
     */
    internal fun fill(
        template: String,
        start: Long,
        end: Long,
        now: Long,
        localZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        if ('{' !in template) return template
        fun epochFor(name: String) = when (name) {
            "utcend", "end" -> end
            "lutc", "now", "timestamp" -> now
            else -> start
        }
        var out = formatted.replace(template) { match ->
            val at = DateParts.of(epochFor(match.groupValues[1]), TimeZone.UTC)
            match.groupValues[2].map { letter -> at.part(letter) ?: letter.toString() }.joinToString("")
        }
        out = divided.replace(out) { match ->
            val divisor = match.groupValues[2].toLongOrNull()?.coerceAtLeast(1) ?: 1
            ((if (match.groupValues[1] == "duration") end - start else now - start) / divisor).toString()
        }
        val local = DateParts.of(start, localZone)
        return plain.replace(out) { match ->
            when (val name = match.groupValues[1]) {
                "duration" -> (end - start).toString()
                "offset" -> (now - start).toString()
                else -> name.singleOrNull()?.let(local::part) ?: epochFor(name).toString()
            }
        }
    }

    private class DateParts(at: LocalDateTime) {
        private val date = at.date.toString().split('-')
        val year = date[0]
        val month = date[1]
        val day = date[2]
        val hour = at.hour.toString().padStart(2, '0')
        val minute = at.minute.toString().padStart(2, '0')
        val second = at.second.toString().padStart(2, '0')

        /** The part a template letter names. */
        fun part(letter: Char): String? = when (letter) {
            'Y' -> year
            'm' -> month
            'd' -> day
            'H' -> hour
            'M' -> minute
            'S' -> second
            else -> null
        }

        companion object {
            fun of(epochSecond: Long, zone: TimeZone) = DateParts(Instant.fromEpochSeconds(epochSecond).toLocalDateTime(zone))
        }
    }
}

/** Which channels' past the guide read keeps beyond the usual few hours, by guide id and by name. */
internal class LiveTvEpgArchiveRequest(channels: List<LiveTvChannel>) {
    val millisByEpgKey = HashMap<String, Long>()
    val millisByName = HashMap<String, Long>()

    /** So a list of thousands of catch-up channels does not fill the phone's memory. */
    val maxPastPerChannel: Int

    init {
        var count = 0
        channels.forEach { channel ->
            val past = channel.catchup?.archiveMillis ?: return@forEach
            count++
            channel.epgId?.trim()?.takeIf(String::isNotBlank)?.let { id ->
                val key = liveTvEpgKey(id)
                millisByEpgKey[key] = maxOf(past, millisByEpgKey[key] ?: 0L)
            }
            normalizeEpgChannelName(channel.name).takeIf(String::isNotBlank)?.let { name ->
                millisByName[name] = maxOf(past, millisByName[name] ?: 0L)
            }
        }
        maxPastPerChannel = (MAX_ARCHIVED_PROGRAMS / count.coerceAtLeast(1)).coerceIn(24, 600)
    }

    private companion object {
        const val MAX_ARCHIVED_PROGRAMS = 60_000
    }
}

/**
 * [fresh] with the past days it no longer lists, from what the last read had ([previous]): many
 * guides only go a day back, so the week fills up as the app is used.
 */
internal fun keepArchivedPrograms(
    channels: List<LiveTvChannel>,
    fresh: Map<String, List<LiveTvEpgProgram>>,
    previous: Map<String, List<LiveTvEpgProgram>>,
    nowMillis: Long,
): Map<String, List<LiveTvEpgProgram>> {
    if (previous.isEmpty()) return fresh
    val result = HashMap(fresh)
    channels.forEach { channel ->
        val past = channel.catchup?.archiveMillis ?: return@forEach
        val listed = fresh[channel.id]?.takeIf { it.isNotEmpty() } ?: return@forEach
        val kept = previous[channel.id].orEmpty().filter {
            it.endMillis > nowMillis - past && it.endMillis <= listed.first().startMillis
        }
        if (kept.isNotEmpty()) result[channel.id] = kept.map { it.copy(description = null, category = null) } + listed
    }
    return result
}

/** [older] programmes that ended before the first of [listed], then [listed]. */
internal fun withOlderPrograms(older: List<LiveTvEpgProgram>, listed: List<LiveTvEpgProgram>): List<LiveTvEpgProgram> {
    val first = listed.firstOrNull()?.startMillis ?: Long.MAX_VALUE
    val before = older.filter { it.endMillis <= first }
    return if (before.isEmpty()) listed else before + listed
}
