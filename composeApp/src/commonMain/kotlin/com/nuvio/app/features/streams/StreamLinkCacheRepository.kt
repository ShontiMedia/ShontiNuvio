package com.nuvio.app.features.streams

import com.nuvio.app.core.storage.ProfileScopedKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedStreamLink(
    val url: String = "",
    val streamName: String,
    val addonName: String,
    val addonId: String,
    val cachedAtMs: Long,
    val requestHeaders: Map<String, String> = emptyMap(),
    val responseHeaders: Map<String, String> = emptyMap(),
    val filename: String? = null,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val sources: List<String> = emptyList(),
    val bingeGroup: String? = null,
    val streamType: String? = null,
    val contentLanguage: String? = null,
    val addonLogo: String? = null,
    val streamDescription: String? = null,
    val clearKeys: String? = null,
    /** A built-in Usenet release's NZB, kept without its indexer's API key; [url] is then blank. */
    val nzbUrl: String? = null,
    /** The kept release's name, which its binge group and outcome are found by. */
    val releaseTitle: String? = null,
    val publishedAt: Long? = null,
    /** The season and episode the kept release was searched by, when the episode's own numbering differs. */
    val usenetSeason: Int? = null,
    val usenetEpisode: Int? = null,
    /** Shonti: put back after a later source failed. It only marks the last played source, it is not reopened by itself. */
    val markOnly: Boolean = false,
)

internal expect fun epochMs(): Long

object StreamLinkCacheRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Shonti: a link is saved when its source is opened, before it is known to play. The link it replaced is kept here,
     * so when the new one fails the source that did play is marked "הופעל לאחרונה" again.
     */
    private val replacedLinks = mutableMapOf<String, CachedStreamLink>()

    fun lastUsed(contentKey: String): CachedStreamLink? {
        val raw = StreamLinkCacheStorage.loadEntry(hashedKey(contentKey)) ?: return null
        return runCatching { json.decodeFromString(CachedStreamLink.serializer(), raw) }.getOrNull()
    }

    fun contentKey(
        type: String,
        videoId: String,
        parentMetaId: String? = null,
        season: Int? = null,
        episode: Int? = null,
    ): String {
        val normalizedType = type.lowercase()
        return if (!parentMetaId.isNullOrBlank() && season != null && episode != null) {
            "$normalizedType|${parentMetaId.trim()}|s$season|e$episode|$videoId"
        } else {
            "$normalizedType|$videoId"
        }
    }

    fun save(
        contentKey: String,
        url: String,
        streamName: String,
        addonName: String,
        addonId: String,
        requestHeaders: Map<String, String> = emptyMap(),
        responseHeaders: Map<String, String> = emptyMap(),
        filename: String? = null,
        videoHash: String? = null,
        videoSize: Long? = null,
        infoHash: String? = null,
        fileIdx: Int? = null,
        sources: List<String> = emptyList(),
        bingeGroup: String? = null,
        streamType: String? = null,
        contentLanguage: String? = null,
        addonLogo: String? = null,
        streamDescription: String? = null,
        clearKeys: String? = null,
        nzbUrl: String? = null,
        releaseTitle: String? = null,
        publishedAt: Long? = null,
        usenetSeason: Int? = null,
        usenetEpisode: Int? = null,
    ) {
        val entry = CachedStreamLink(
            url = url,
            streamName = streamName,
            addonName = addonName,
            addonId = addonId,
            cachedAtMs = epochMs(),
            requestHeaders = requestHeaders,
            responseHeaders = responseHeaders,
            filename = filename,
            videoHash = videoHash,
            videoSize = videoSize,
            infoHash = infoHash,
            fileIdx = fileIdx,
            sources = sources,
            bingeGroup = bingeGroup,
            streamType = streamType,
            contentLanguage = contentLanguage,
            addonLogo = addonLogo,
            streamDescription = streamDescription,
            clearKeys = clearKeys,
            nzbUrl = nzbUrl,
            releaseTitle = releaseTitle,
            publishedAt = publishedAt,
            usenetSeason = usenetSeason,
            usenetEpisode = usenetEpisode,
        )
        val payload = json.encodeToString(CachedStreamLink.serializer(), entry)
        val replaced = lastUsed(contentKey)
        val replacedKey = ProfileScopedKey.of(hashedKey(contentKey))
        when {
            replaced == null -> replacedLinks.remove(replacedKey)
            !replaced.isSameSource(entry) -> replacedLinks[replacedKey] = replaced
        }
        StreamLinkCacheStorage.saveEntry(hashedKey(contentKey), payload)
        // Shonti: entries now outlive the reuse window (the sources list marks the last played
        // source for 30 days), so links older than that are dropped here.
        runCatching {
            StreamLinkCacheStorage.pruneOlderThan(epochMs() - com.nuvio.app.shonti.ShontiLastPlayed.MAX_AGE_MS) { raw ->
                CACHED_AT.find(raw)?.groupValues?.get(1)?.toLongOrNull()
            }
        }
        _changes.value += 1
    }

    private val CACHED_AT = Regex("\"cachedAtMs\":(\\d+)")

    /** Drops the link of a source that failed; the one played before it, if any, stays as the last played mark. */
    fun remove(contentKey: String) {
        val hashed = hashedKey(contentKey)
        val replaced = replacedLinks.remove(ProfileScopedKey.of(hashed))
        if (replaced != null) {
            StreamLinkCacheStorage.saveEntry(
                hashed,
                json.encodeToString(CachedStreamLink.serializer(), replaced.copy(markOnly = true)),
            )
        } else {
            StreamLinkCacheStorage.removeEntry(hashed)
        }
        _changes.value += 1
    }

    fun getValid(contentKey: String, maxAgeMs: Long, includeMarkOnly: Boolean = false): CachedStreamLink? {
        if (maxAgeMs <= 0L) return null
        val raw = StreamLinkCacheStorage.loadEntry(hashedKey(contentKey)) ?: return null
        val entry = runCatching {
            json.decodeFromString(CachedStreamLink.serializer(), raw)
        }.getOrNull() ?: run {
            StreamLinkCacheStorage.removeEntry(hashedKey(contentKey))
            return null
        }
        val age = epochMs() - entry.cachedAtMs
        // Shonti: an entry past this caller's age is kept (the last played mark reads it with a
        // longer age); old entries are dropped in save().
        if (entry.cachedAtMs <= 0L) {
            StreamLinkCacheStorage.removeEntry(hashedKey(contentKey))
            return null
        }
        if (age > maxAgeMs) return null
        if (entry.markOnly && !includeMarkOnly) return null
        if (entry.url.isBlank() && entry.infoHash.isNullOrBlank() && entry.nzbUrl.isNullOrBlank()) {
            StreamLinkCacheStorage.removeEntry(hashedKey(contentKey))
            return null
        }
        return entry
    }

    /**
     * Patches only the videoHash (and optionally videoSize) on an existing cache
     * entry without touching any other fields or resetting cachedAtMs.
     * Does nothing when no entry exists for [contentKey].
     */
    fun updateVideoHash(contentKey: String, videoHash: String?, videoSize: Long?) {
        val hashed = hashedKey(contentKey)
        val raw = StreamLinkCacheStorage.loadEntry(hashed) ?: return
        val existing = runCatching {
            json.decodeFromString(CachedStreamLink.serializer(), raw)
        }.getOrNull() ?: return
        val updated = existing.copy(
            videoHash = videoHash ?: existing.videoHash,
            videoSize = videoSize ?: existing.videoSize,
        )
        val payload = json.encodeToString(CachedStreamLink.serializer(), updated)
        StreamLinkCacheStorage.saveEntry(hashed, payload)
    }

    private fun hashedKey(contentKey: String): String {
        val hash = contentKey.fold(0L) { acc, c -> acc * 31 + c.code }.toULong()
        return "stream_link_$hash"
    }
}

private fun CachedStreamLink.isSameSource(other: CachedStreamLink): Boolean {
    if (!nzbUrl.isNullOrBlank() || !other.nzbUrl.isNullOrBlank()) return nzbUrl == other.nzbUrl
    if (!infoHash.isNullOrBlank() && !other.infoHash.isNullOrBlank()) {
        return infoHash.equals(other.infoHash, ignoreCase = true) && fileIdx == other.fileIdx
    }
    if (url.isNotBlank() && url == other.url) return true
    return addonId == other.addonId && filename == other.filename &&
        streamName == other.streamName && streamDescription == other.streamDescription
}

fun CachedStreamLink.matches(stream: StreamItem): Boolean {
    nzbUrl?.takeIf { it.isNotBlank() }?.let { return it == stream.nzbUrl }
    infoHash?.takeIf { it.isNotBlank() }?.let { hash ->
        if (stream.p2pInfoHash.equals(hash, ignoreCase = true)) {
            return fileIdx == null || stream.p2pFileIdx == null || fileIdx == stream.p2pFileIdx
        }
    }
    if (url.isNotBlank() && (url == stream.url || url == stream.playableDirectUrl)) return true
    if (addonId != stream.addonId) return false
    val cachedFilename = filename?.takeIf { it.isNotBlank() }
    if (cachedFilename != null && cachedFilename == stream.behaviorHints.filename) return true
    return streamName == stream.streamLabel && !streamDescription.isNullOrBlank() && streamDescription == stream.streamSubtitle
}
