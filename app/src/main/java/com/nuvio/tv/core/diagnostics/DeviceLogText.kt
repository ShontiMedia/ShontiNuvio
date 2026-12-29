package com.nuvio.tv.core.diagnostics

private val linkRegex = Regex("""(?i)\b([a-z][a-z0-9+.-]*)://([^/\s?#"'<>\\]*)[^\s"'<>]*""")

/** Text for the device log, with every link cut to its host: paths and queries often hold a key. */
internal fun deviceLogText(text: String?): String =
    text.orEmpty().replace(linkRegex) { "${it.groupValues[1]}://${it.groupValues[2].substringAfterLast('@')}" }
