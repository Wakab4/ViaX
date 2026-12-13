package moe.via.browser.feature.adblock.rules

import moe.via.browser.feature.adblock.rules.HttpModifier.Kind
import okhttp3.Headers

internal data class RequestRules(val block: NetworkRule?, val http: HttpFilterPlan?) {
    companion object {
        val NONE = RequestRules(null, null)
    }
}

private val NetworkRule.modifier get() = checkNotNull(http)

/** A snapshot of the matching rules. No index lock is held while the resource is loaded. */
internal class HttpFilterPlan private constructor(
    private val active: List<NetworkRule>,
    private val exceptions: List<NetworkRule>,
) {
    val replacements = active.filter { it.modifier.kind == Kind.REPLACE }
        .sortedBy { it.modifier.value }.mapNotNull { it.modifier.replacement }
    val removeFromRequest = active.mapNotNull { rule ->
        val action = rule.modifier
        if (action.kind == Kind.REMOVE_HEADER && action.value.startsWith("request:")) action.value.substringAfter(':') else null
    }.toSet()
    private val cookies = active.filter { it.modifier.kind == Kind.COOKIE }

    private fun cookieActions(name: String): List<CookieModifier> = cookies.mapNotNull { rule ->
        val cookie = rule.modifier.cookie ?: return@mapNotNull null
        if (!cookie.selects(name) || exceptions.any {
                (it.important || !rule.important) && it.modifier.cookie?.selects(name) == true
            }) null else cookie
    }

    fun requestCookie(field: String): String? {
        if (cookies.isEmpty()) return field
        return field.split(';').map(String::trim).filterNot { pair ->
            cookieActions(pair.substringBefore('=').trim()).any { it.suppress }
        }.joinToString("; ").ifEmpty { null }
    }

    fun responseCookie(field: String): String? {
        if (cookies.isEmpty()) return field
        var result = field
        for (cookie in cookieActions(field.substringBefore('=').trim())) {
            if (cookie.suppress) return null
            result = cookie.update(result)
        }
        return result
    }

    fun response(headers: Headers): List<NetworkRule> {
        val conditional = exceptions.filter { it.modifier.conditional && it.modifier.accepts(headers) }
        return active.filter { rule ->
            rule.modifier.accepts(headers) && conditional.none { cancels(it, rule) }
        }
    }

    companion object {
        fun create(candidates: List<NetworkRule>, thirdParty: Boolean): HttpFilterPlan? {
            if (candidates.none { !it.exception }) return null
            val exceptions = candidates.filter { it.exception }
            val active = candidates.filter { rule ->
                !rule.exception && exceptions.none { allow ->
                    !allow.modifier.conditional && (cancels(allow, rule) || stealthException(allow, rule, thirdParty))
                }
            }
            return if (active.isEmpty()) null else HttpFilterPlan(active, exceptions)
        }

        private fun cancels(allow: NetworkRule, rule: NetworkRule): Boolean {
            if (rule.important && !allow.important) return false
            val exception = allow.modifier
            val action = rule.modifier
            return exception.kind == action.kind && (exception.value.isEmpty() || exception.value == action.value)
        }

        // Only map tracking protections with an equivalent filter action. Browser privacy switches
        // and explicit cookie/parameter filters are independent of AdGuard's tracking module.
        private fun stealthException(allow: NetworkRule, rule: NetworkRule, thirdParty: Boolean): Boolean {
            if (allow.modifier.kind != Kind.STEALTH || rule.modifier.kind != Kind.REMOVE_HEADER ||
                rule.important && !allow.important) return false
            val protection = when (rule.modifier.value) {
                "request:referer" -> "referrer"
                "request:x-client-data" -> "xclientdata"
                "request:authorization" -> if (thirdParty) "3p-auth" else return false
                "request:user-agent" -> "useragent"
                else -> return false
            }
            val options = allow.modifier.value
            return options.isEmpty() || protection in options.split('|')
        }
    }
}
