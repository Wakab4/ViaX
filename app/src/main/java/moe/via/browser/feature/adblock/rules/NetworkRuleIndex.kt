package moe.via.browser.feature.adblock.rules

import android.net.Uri

/** Lookups share an index, but blocking, redirection and parameter removal have distinct priorities. */
class NetworkRuleIndex {
    private val domains = hashMapOf<String, Int>()
    private val buckets = hashMapOf<String, MutableSet<NetworkRule>>()
    private val bySource = hashMapOf<String, MutableSet<NetworkRule>>()
    private val generic = linkedSetOf<NetworkRule>()
    private val disabled = hashMapOf<NetworkRule, Int>()
    private val duplicates = hashMapOf<NetworkRule, Int>()
    private val actions = IntArray(FilterAction.entries.size)
    var popupCount = 0
        private set

    private fun key(rule: NetworkRule) = rule.fastDomain()?.let { NetworkRule("||" + it.lowercase() + "^") } ?: rule
    fun disable(rule: NetworkRule) { val k = key(rule); disabled[k] = (disabled[k] ?: 0) + 1 }
    fun enable(rule: NetworkRule) = decrement(disabled, key(rule))
    private fun <T> decrement(map: MutableMap<T, Int>, key: T) {
        val count = map[key] ?: return
        if (count == 1) map.remove(key) else map[key] = count - 1
    }
    private fun tokens(rule: NetworkRule) = if (rule.isRegex) emptySequence() else FilterPattern.tokens(rule.pattern?.lowercase())
    private fun sources(rule: NetworkRule) = rule.domains.orEmpty().filterNot { it.startsWith('~') }
    private fun indexedScope(s: String) = !s.startsWith('/') && '*' !in s.removeSuffix(".*")

    fun add(rule: NetworkRule) {
        actions[rule.action.ordinal]++
        if (!rule.exception && rule.flags and NetworkRule.POPUP != 0) popupCount++
        rule.fastDomain()?.lowercase()?.let { domains[it] = (domains[it] ?: 0) + 1; return }
        val literals = tokens(rule).distinct().toList()
        val scopes = sources(rule)
        val newRule = when {
            literals.isNotEmpty() -> {
                if (literals.any { buckets[it]?.contains(rule) == true }) false
                else buckets.getOrPut(literals.minBy { buckets[it]?.size ?: 0 }) { linkedSetOf() }.add(rule)
            }
            scopes.isNotEmpty() && scopes.all(::indexedScope) -> {
                var added = false
                for (scope in scopes) if (bySource.getOrPut(scope.lowercase()) { linkedSetOf() }.add(rule)) added = true
                added
            }
            else -> generic.add(rule)
        }
        if (!newRule) duplicates[rule] = (duplicates[rule] ?: 0) + 1
    }

    fun remove(rule: NetworkRule) {
        actions[rule.action.ordinal]--
        if (!rule.exception && rule.flags and NetworkRule.POPUP != 0) popupCount--
        rule.fastDomain()?.lowercase()?.let { decrement(domains, it); return }
        if (rule in duplicates) { decrement(duplicates, rule); return }
        for (token in tokens(rule)) buckets[token]?.let { if (it.remove(rule) && it.isEmpty()) buckets.remove(token) }
        for (scope in sources(rule)) bySource[scope.lowercase()]?.let { if (it.remove(rule) && it.isEmpty()) bySource.remove(scope.lowercase()) }
        generic.remove(rule)
    }

    private fun matching(url: String, origin: String?, types: Int, method: String, effect: FilterAction? = null): Set<NetworkRule> {
        val host = FilterUrls.host(url)
        val page = FilterUrls.host(origin)
        val thirdParty = FilterUrls.thirdParty(host, page)
        val result = linkedSetOf<NetworkRule>()
        fun consider(rule: NetworkRule) {
            if (effect != null && rule.action != effect ||
                effect == null && rule.action !in BLOCK_ACTIONS || rule in disabled || rule in result) return
            if (rule.matches(url, host, page, types, thirdParty, method)) result.add(rule)
        }
        if (effect == null) for (hostKey in FilterUrls.suffixes(host)) {
            if (hostKey in domains) {
                val rule = NetworkRule("||$hostKey^")
                if (rule !in disabled) result.add(rule)
            }
        }
        val lower = url.lowercase()
        val start = lower.indexOf("://").let { if (it < 0) 0 else it + 3 }
        for (i in start..lower.length - 5) buckets[lower.substring(i, i + 5)]?.forEach(::consider)
        for (scope in FilterUrls.suffixes(page)) bySource[scope]?.forEach(::consider)
        for (entity in FilterUrls.suffixes(page?.let(FilterUrls::entity))) bySource["$entity.*"]?.forEach(::consider)
        generic.forEach(::consider)
        return result
    }

    fun match(url: String, origin: String?, types: Int, method: String = "GET", skipGeneric: Boolean = false): NetworkRule? {
        val found = matching(url, origin, types, method)
        val allow = found.filter { it.exception && it.action == FilterAction.BLOCK }.maxByOrNull { it.important }
        val redirections = found.filter { rule -> !rule.exception && rule.action != FilterAction.BLOCK &&
            !(skipGeneric && rule.generic) && found.none { e -> e.exception && e.action != FilterAction.BLOCK &&
                (e.important || !rule.important) && (e.argument.isEmpty() ||
                    e.argument.substringBefore(':') == rule.argument.substringBefore(':')) } }
        val blocks = found.filter { !it.exception && it.action == FilterAction.BLOCK && !(skipGeneric && it.generic) } +
            redirections.filter { it.action == FilterAction.REDIRECT }
        val block = blocks.maxByOrNull { it.important }
        if (block == null || allow != null && (allow.important || !block.important)) return allow
        val redirect = redirections.filter { !block.important || it.important }
            .maxByOrNull { it.argument.substringAfterLast(':', "0").toIntOrNull() ?: 0 }
        return redirect ?: block
    }

    fun cleanUrl(url: String, origin: String?, types: Int, method: String): String {
        val start = url.indexOf('?')
        val fragment = url.indexOf('#').let { if (it < 0) url.length else it }
        if (start < 0 || start >= fragment || method != "GET" && method != "HEAD") return url
        if (!has(FilterAction.REMOVE_PARAM)) return url
        val matches = matching(url, origin, types, method, FilterAction.REMOVE_PARAM)
        val removals = matches.filterNot { it.exception }
        val exceptions = matches.filter { it.exception }
        if (removals.isEmpty()) return url
        val original = url.substring(start + 1, fragment).split('&')
        val retained = original.filterNot { pair ->
            val name = Uri.decode(pair.substringBefore('=').replace('+', ' '))
            val value = Uri.decode(pair.substringAfter('=', "").replace('+', ' '))
            fun selects(rule: NetworkRule): Boolean {
                val target = rule.argument.removePrefix("~")
                val regex = FilterSyntax.regexBody(target)
                val matches = when {
                    target.isEmpty() -> true
                    regex != null -> runCatching { Regex(regex).containsMatchIn("$name=$value") }.getOrDefault(false)
                    else -> name == target
                }
                return matches != rule.argument.startsWith('~')
            }
            removals.any { rule -> selects(rule) && exceptions.none { (it.important || !rule.important) && selects(it) } }
        }
        if (retained.size == original.size) return url
        return url.substring(0, start) + (if (retained.isEmpty()) "" else "?" + retained.joinToString("&")) + url.substring(fragment)
    }

    fun has(action: FilterAction) = actions[action.ordinal] > 0
    companion object {
        private val BLOCK_ACTIONS = setOf(FilterAction.BLOCK, FilterAction.REDIRECT, FilterAction.REDIRECT_IF_BLOCKED)
    }
}
