package com.nuvio.tv.core.diagnostics

import io.sentry.Breadcrumb
import io.sentry.SentryEvent

/**
 * Removes what could identify or impersonate a viewer from crash reports. Add-on links carry the viewer's
 * debrid key or personal token in the path itself, so only the scheme and host of any link may leave the
 * device, in breadcrumbs as well as in exception messages.
 */
internal object SentryPrivacy {

    private const val REDACTED = "<redacted>"

    private val link = Regex("""([A-Za-z][A-Za-z0-9+.\-]*)://([^\s"'<>]+)""")
    private val authorityEnd = charArrayOf('/', '?', '#', '\\')
    private val namedSecret = Regex(
        """(?i)\b(authorization|bearer|cookie|password|passwd|secret|token|api[_-]?key|[a-z]+[_-](?:token|key|secret)|realdebrid|premiumize|alldebrid|torbox|debridlink|easydebrid|offcloud|putio)("?\s*[=:]\s*"?|\s+)(?:bearer\s+)?[^\s"'&,;|/}]+"""
    )

    /** A long run with a digit in it reads as a key or id; class and method names have no digits this way. */
    private val opaque = Regex("""(?<![A-Za-z0-9_\-])(?=[A-Za-z_\-]*\d)[A-Za-z0-9_\-]{24,}""")

    fun scrub(text: String): String {
        val withoutLinks = link.replace(text) { match ->
            val authority = match.groupValues[2].let { rest ->
                rest.indexOfAny(authorityEnd).let { if (it < 0) rest else rest.substring(0, it) }
            }
            "${match.groupValues[1]}://${authority.substringAfterLast('@').trimEnd(')', ']', ',', '.', ';')}"
        }
        return opaque.replace(namedSecret.replace(withoutLinks) { "${it.groupValues[1]}=$REDACTED" }, REDACTED)
    }

    fun scrub(breadcrumb: Breadcrumb): Breadcrumb {
        breadcrumb.message = breadcrumb.message?.let(::scrub)
        breadcrumb.data.entries.toList().forEach { (key, value) ->
            if (value is String) breadcrumb.setData(key, scrub(value))
        }
        return breadcrumb
    }

    fun scrub(event: SentryEvent): SentryEvent {
        event.request = null
        event.user = null
        event.message?.let { message ->
            message.message = message.message?.let(::scrub)
            message.formatted = message.formatted?.let(::scrub)
            message.params = message.params?.map(::scrub)
        }
        event.exceptions?.forEach { exception -> exception.value = exception.value?.let(::scrub) }
        return event
    }
}
