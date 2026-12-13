package moe.via.browser.feature.adblock.rules

import okhttp3.Headers

/** Keep the original arguments as the equality key for duplicate and badfilter rules. */
@ConsistentCopyVisibility
data class HttpModifier private constructor(
    val kind: Kind,
    val value: String,
    private val header: String?,
    private val matchCase: Boolean,
) {
    enum class Kind { HEADER, REMOVE_HEADER, COOKIE, CSP, REPLACE, STEALTH }

    private val headerName = header?.substringBefore(':')
    private val headerValue = header?.takeIf { ':' in it }?.substringAfter(':')?.let(::unescape)
    private val headerRegex = headerValue?.let(FilterSyntax::regexBody)?.let {
        if (matchCase) Regex(it) else Regex(it, RegexOption.IGNORE_CASE)
    }
    internal val cookie = if (kind == Kind.COOKIE) CookieModifier(value) else null
    internal val replacement = if (kind == Kind.REPLACE && value.isNotEmpty()) TextReplacement(value) else null
    internal val conditional get() = header != null

    internal fun accepts(headers: Headers): Boolean {
        val name = headerName ?: return true
        return headers.values(name).any { field ->
            headerValue == null || (headerRegex?.containsMatchIn(field) ?: (field == headerValue))
        }
    }

    companion object {
        private val kinds = mapOf(
            "header" to Kind.HEADER, "removeheader" to Kind.REMOVE_HEADER, "cookie" to Kind.COOKIE,
            "csp" to Kind.CSP, "replace" to Kind.REPLACE, "stealth" to Kind.STEALTH,
        )
        internal val names = kinds.keys
        private val fieldName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private val protectedHeaders = setOf(
            "origin", "timing-allow-origin", "allow", "content-security-policy", "content-security-policy-report-only",
            "expect-ct", "feature-policy", "permissions-policy", "origin-isolation", "origin-agent-cluster",
            "strict-transport-security", "upgrade-insecure-requests", "x-content-type-options", "x-download-options",
            "x-frame-options", "x-permitted-cross-domain-policies", "x-powered-by", "x-xss-protection",
            "public-key-pins", "public-key-pins-report-only", "p3p", "referrer-policy", "content-type", "content-length",
            "accept", "accept-encoding", "host", "connection", "transfer-encoding", "upgrade", "content-encoding",
        )
        private fun removable(name: String) = fieldName.matches(name) && name !in protectedHeaders &&
            !name.startsWith("access-control-") && !name.startsWith("cross-origin-") && !name.startsWith("sec-")

        internal fun unescape(value: String) = value.replace("\\,", ",").replace("\\$", "$")

        internal fun parse(options: List<String>, exception: Boolean, trusted: Boolean, matchCase: Boolean): HttpModifier? {
            var action: Kind? = null
            var header: String? = null
            var value = ""
            for (option in options) {
                val kind = kinds[option.substringBefore('=')] ?: continue
                val argument = option.substringAfter('=', "")
                if (argument.any { it < ' ' || it == '\u007f' }) return null
                if (kind == Kind.HEADER) {
                    if (header != null || !fieldName.matches(argument.substringBefore(':'))) return null
                    header = argument
                } else {
                    if (action != null) return null
                    action = kind
                    value = argument
                }
            }
            val kind = action ?: Kind.HEADER
            when (kind) {
                Kind.HEADER -> if (header == null) return null
                Kind.REMOVE_HEADER -> {
                    value = value.lowercase()
                    if (!trusted || header != null && value.startsWith("request:")) return null
                    if (!(exception && value.isEmpty()) && !removable(value.removePrefix("request:"))) return null
                }
                Kind.COOKIE -> if (header != null) return null
                Kind.CSP -> {
                    if (!exception && value.isBlank() || ',' in value || '$' in value) return null
                    if (value.split(';').any { it.trimStart().startsWith("report-", true) }) return null
                }
                Kind.REPLACE -> if (!trusted || header != null || !exception && value.isEmpty()) return null
                Kind.STEALTH -> if (!exception || header != null) return null
            }
            return try {
                HttpModifier(kind, value, header, matchCase)
            } catch (_: IllegalArgumentException) {
                // Invalid regex or modifier arguments invalidate the whole rule.
                null
            }
        }
    }
}

internal class CookieModifier(value: String) {
    private val name = HttpModifier.unescape(value.substringBefore(';').trim())
    private val pattern = FilterSyntax.regexBody(name)?.let(::Regex)
    private val attributes = linkedMapOf<String, String>()
    val suppress get() = attributes.isEmpty() || attributes["max-age"] == "0"

    init {
        require(!name.startsWith('/') || pattern != null)
        for (option in value.split(';').drop(1)) {
            val entry = option.substringAfter('=', "").trim()
            when (option.substringBefore('=').trim().lowercase()) {
                "maxage" -> {
                    val seconds = entry.toLongOrNull()
                    require(seconds != null && seconds >= 0)
                    attributes["max-age"] = seconds.toString()
                }
                "samesite" -> {
                    require(entry.lowercase() in setOf("strict", "lax", "none"))
                    attributes["samesite"] = entry
                }
                else -> throw IllegalArgumentException("Unknown cookie option")
            }
        }
    }

    fun selects(key: String) = name.isEmpty() || (pattern?.containsMatchIn(key) ?: (name == key))

    fun update(field: String): String {
        val parts = field.split(';').map { it.trim() }
        val kept = parts.drop(1).filterNot { it.substringBefore('=').trim().lowercase() in attributes }
        return (parts.take(1) + kept + attributes.map { (key, value) -> "$key=$value" }).joinToString("; ")
    }
}
