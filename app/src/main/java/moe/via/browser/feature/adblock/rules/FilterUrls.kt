package moe.via.browser.feature.adblock.rules

import android.net.Uri
import android.util.LruCache
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** URL classification used by the reference filter engine, separate from browser site settings. */
object FilterUrls {
    private val baseDomains = object : LruCache<String, String>(256) {
        override fun create(key: String) = "https://$key/".toHttpUrlOrNull()?.topPrivateDomain() ?: key
    }
    private val expressions = object : LruCache<String, Regex>(128) {
        override fun create(key: String): Regex? = runCatching { Regex(key, RegexOption.IGNORE_CASE) }.getOrNull()
    }
    fun host(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        return Uri.parse(if ("://" in url) url else "https://$url").host?.trimEnd('.')?.lowercase()
    }
    fun baseDomain(host: String): String = baseDomains.get(host)
    fun suffixes(host: String?): Sequence<String> = generateSequence(host) {
        it.substringAfter('.', "").takeIf(String::isNotEmpty)
    }
    fun entity(host: String): String? {
        if (':' in host || host.all { it == '.' || it.isDigit() }) return null
        val suffix = baseDomain(host).substringAfter('.', "")
        return if (suffix.isEmpty()) null else host.removeSuffix(".$suffix")
    }
    fun inScope(host: String?, scope: String): Boolean {
        if (host == null) return false
        FilterSyntax.regexBody(scope)?.let { return expressions.get(it)?.containsMatchIn(host) == true }
        if (scope.endsWith(".*")) return within(entity(host), scope.dropLast(2))
        if ('*' in scope) {
            val expression = scope.split('*').joinToString(".*") { Regex.escape(it) }
            return expressions.get("^(?:.*\\.)?(?:" + expression + ")$")?.matches(host) == true
        }
        return within(host, scope)
    }
    fun within(host: String?, domain: String): Boolean = host != null &&
        (host.equals(domain, ignoreCase = true) || host.endsWith(".$domain", ignoreCase = true))

    fun thirdParty(requestHost: String?, pageHost: String?): Boolean =
        requestHost != null && pageHost != null && !within(requestHost, baseDomain(pageHost))
}
