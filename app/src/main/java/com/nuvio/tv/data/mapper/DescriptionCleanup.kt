package com.nuvio.tv.data.mapper

/**
 * ShontiNuvio: an addon's description that is really a server error ("404 - NOT FOUND", "Internal Server
 * Error", an HTML error page) is no description at all. Some addons pass on what their own source answered,
 * and the Home screen showed "404 - NOT FOUND" under many titles. Such text is dropped, so the title shows
 * no description (or the one filled in from elsewhere) instead.
 */
private val ERROR_TEXT = Regex(
    """^\s*(?:(?:error|http)\s*)?(?:[45]\d\d)?\s*[-:–]?\s*(?:not\s*found|internal\s*server\s*error|bad\s*gateway|bad\s*request|forbidden|unauthori[sz]ed|service\s*unavailable|gateway\s*time-?out|too\s*many\s*requests)\s*[.!]?\s*$""",
    RegexOption.IGNORE_CASE
)
private val BARE_CODE = Regex("""^\s*(?:error\s*)?[45]\d\d\s*$""", RegexOption.IGNORE_CASE)

internal fun String?.withoutErrorText(): String? {
    val s = this ?: return null
    if (s.isBlank()) return s
    if (s.length <= 80 && (ERROR_TEXT.matches(s) || BARE_CODE.matches(s))) return null
    val head = s.trimStart().take(15).lowercase()
    if (head.startsWith("<!doctype html") || head.startsWith("<html")) return null
    return s
}

/**
 * ShontiNuvio: AIOStreams answers for an addon of its that failed with a made-up title, id
 * "aiostreamserror.{errorTitle, errorDescription}" ("[❌] Shonti live tv", "404 - NOT FOUND"). It is not
 * the title asked for: a page took its name, and playing it found no streams.
 */
internal fun isAddonErrorId(id: String?): Boolean = id?.startsWith("aiostreamserror", ignoreCase = true) == true

/** [MetaResponseDto.meta], unless it is an addon's error stand-in ([isAddonErrorId]). */
internal fun com.nuvio.tv.data.remote.dto.MetaResponseDto.realMeta(): com.nuvio.tv.data.remote.dto.MetaDto? =
    meta?.takeUnless { isAddonErrorId(it.id) }
