package moe.via.browser.feature.adblock.rules

/** Source restrictions shared by page-script and cosmetic subscription rules. */
internal data class PageScope(val domains: List<String>, val path: String? = null, val urlMask: String? = null) {
    val positive = domains.filterNot { it.startsWith('~') }
    private val negative = domains.filter { it.startsWith('~') }.map { it.substring(1) }
    val generic get() = (positive.isEmpty() || "*" in positive) && path == null && urlMask == null
    private val pathRegex = path?.let(FilterSyntax::regexBody)?.let { runCatching { Regex(it) }.getOrNull() }
    private val urlRegex = urlMask?.let(FilterSyntax::regexBody)?.let { runCatching { Regex(it) }.getOrNull() }
    private fun accepts(mask: String, regex: Regex?, value: String) =
        if (FilterSyntax.regexBody(mask) != null) regex?.containsMatchIn(value) == true else FilterPattern.matches(mask, value)

    fun applies(host: String, address: String): Boolean {
        fun scoped(value: String): Boolean {
            if ('/' !in value || value.startsWith('/')) return FilterUrls.inScope(host, value)
            val domain = value.substringBefore('/')
            return FilterUrls.inScope(host, domain) && FilterPattern.matches("||" + host + "/" + value.substringAfter('/'), address)
        }
        if (negative.any(::scoped)) return false
        if (positive.isNotEmpty() && positive.none(::scoped)) return false
        if (urlMask != null && !accepts(urlMask, urlRegex, address)) return false
        val mask = path ?: return true
        val pathStart = address.indexOf('/', address.indexOf("://") + 3)
        val resource = if (pathStart < 0) "/" else address.substring(pathStart).substringBefore('#')
        if (mask.isEmpty()) return resource == "/"
        return accepts(mask, pathRegex, resource)
    }

    companion object {
        private val anyPage = PageScope(emptyList())
        fun parse(prefix: String): PageScope? {
            var source = prefix.trim()
            if (source.isEmpty()) return anyPage
            var path: String? = null
            var url: String? = null
            if (source.startsWith("[$")) {
                val end = source.lastIndexOf(']')
                if (end < 0) return null
                var domains: String? = null
                for (option in FilterSyntax.split(source.substring(2, end), ',')) {
                    when {
                        option.startsWith("path=") -> path = option.substring(5)
                        option == "path" -> path = ""
                        option.startsWith("url=") -> url = option.substring(4)
                        option.startsWith("domain=") -> domains = FilterSyntax.split(option.substring(7), '|').joinToString(",")
                        else -> return null
                    }
                }
                source = source.substring(end + 1)
                if (domains != null) { if (source.isNotEmpty()) return null; source = domains }
            }
            val domains = if (source.isEmpty()) emptyList() else FilterSyntax.split(source, ',').map { token ->
                token.trim().let { if (it.removePrefix("~").startsWith('/')) it else it.lowercase() }
            }
            if (domains.any { it.isEmpty() || it == "~" }) return null
            return PageScope(domains, path, url)
        }
    }
}

internal interface ScopedFilter { val scope: PageScope }

internal class PageRuleIndex<T : ScopedFilter> {
    private val buckets = hashMapOf<String, MutableSet<T>>()

    private fun keys(rule: T) = rule.scope.positive.map {
        if (it.startsWith('/') || '*' in it.substringBefore('/').removeSuffix(".*")) "" else it.substringBefore('/')
    }.ifEmpty { listOf("") }

    fun add(rule: T) { for (key in keys(rule)) buckets.getOrPut(key) { linkedSetOf() }.add(rule) }
    fun remove(rule: T) {
        for (key in keys(rule)) {
            val bucket = buckets[key] ?: continue
            if (bucket.remove(rule) && bucket.isEmpty()) buckets.remove(key)
        }
    }
    fun applicable(address: String): List<T> {
        if (buckets.isEmpty()) return emptyList()
        val host = FilterUrls.host(address) ?: return emptyList()
        val candidates = linkedSetOf<T>()
        buckets[""]?.let(candidates::addAll)
        for (suffix in FilterUrls.suffixes(host)) buckets[suffix]?.let(candidates::addAll)
        for (entity in FilterUrls.suffixes(FilterUrls.entity(host))) buckets[entity + ".*"]?.let(candidates::addAll)
        return candidates.filter { it.scope.applies(host, address) }
    }
}
