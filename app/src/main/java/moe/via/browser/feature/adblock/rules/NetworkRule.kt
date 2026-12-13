package moe.via.browser.feature.adblock.rules

import moe.via.browser.feature.adblock.FilterRequestTypes

enum class FilterAction { BLOCK, REDIRECT, REDIRECT_IF_BLOCKED, REMOVE_PARAM, HTTP }

data class NetworkRule(
    val pattern: String?, val flags: Int = 0, val domains: List<String>? = null,
    val explicitDocument: Boolean = false, val important: Boolean = false, val caseSensitive: Boolean = false,
    val destinations: List<String>? = null, val denyAllow: List<String>? = null, val methods: List<String>? = null,
    val action: FilterAction = FilterAction.BLOCK, val argument: String = "", val isRegex: Boolean = false,
    val http: HttpModifier? = null,
) {
    val exception get() = flags and 1 != 0
    private var sourceText: String? = null
    private val expression = pattern?.takeIf { isRegex }?.let { value ->
        runCatching { if (caseSensitive) Regex(value) else Regex(value, RegexOption.IGNORE_CASE) }.getOrNull()
    }
    val generic get() = domains.isNullOrEmpty() && destinations.isNullOrEmpty() && !isRegex && pattern?.startsWith('|') != true
    fun text() = sourceText ?: (if (exception) "@@" else "") + pattern.orEmpty()

    fun matches(url: String, host: String?, pageHost: String?, types: Int, thirdParty: Boolean, method: String): Boolean {
        if (action == FilterAction.BLOCK && !exception && types == FilterRequestTypes.DOCUMENT && !explicitDocument) return false
        if (types and PAGE_TYPES != 0 && (!exception || !explicitDocument && flags and types and PAGE_TYPES == 0)) return false
        val acceptedTypes = flags and (ALL_TYPES or PAGE_TYPES)
        if (acceptedTypes != 0 && acceptedTypes and types == 0) return false
        if (types == POPUP && !exception && acceptedTypes and POPUP == 0) return false
        if (flags and 2 != 0 && !thirdParty || flags and 4 != 0 && thirdParty) return false
        val sameHost = pageHost == null || pageHost == host
        if (flags and STRICT_FIRST != 0 && !sameHost || flags and STRICT_THIRD != 0 && sameHost) return false
        if (http?.kind == HttpModifier.Kind.CSP && types != FilterRequestTypes.DOCUMENT && types != FilterRequestTypes.FRAME) return false
        if (!FilterSyntax.scopeMatches(pageHost, domains) || !FilterSyntax.scopeMatches(host, destinations)) return false
        if (denyAllow?.any { FilterUrls.inScope(host, it) } == true) return false
        methods?.let { list ->
            if (method.isBlank()) return false
            if ("~" + method.uppercase() in list || list.any { !it.startsWith('~') } && method.uppercase() !in list) return false
        }
        if (isRegex) return expression?.containsMatchIn(url) == true
        return pattern.isNullOrEmpty() || if (caseSensitive) FilterPattern.matches(pattern, url)
            else FilterPattern.matches(pattern.lowercase(), url.lowercase())
    }

    fun fastDomain(): String? {
        val value = pattern ?: return null
        if (flags != 0 || domains != null || destinations != null || denyAllow != null || methods != null || important ||
            caseSensitive || isRegex || action != FilterAction.BLOCK || value.length < 4 || !value.startsWith("||") || !value.endsWith('^')) return null
        val host = value.substring(2, value.length - 1)
        return host.takeIf { '.' in it && !it.startsWith('.') && !it.endsWith('.') && ".." !in it && it.all { c -> c.isLetterOrDigit() || c in ".-" } }
    }

    companion object {
        const val POPUP = 4096
        const val INLINE_SCRIPT = 32768
        const val ELEMENT_HIDE = 65536
        const val GENERIC_HIDE = 131072
        const val GENERIC_BLOCK = 262144
        const val URL_BLOCK = 524288
        const val OBJECT = 1048576
        const val PING = 2097152
        const val CONTENT = 4194304
        private const val STRICT_FIRST = 8388608
        private const val STRICT_THIRD = 16777216
        const val PAGE_TYPES = INLINE_SCRIPT or ELEMENT_HIDE or GENERIC_HIDE or GENERIC_BLOCK or URL_BLOCK or CONTENT
        const val ALL_TYPES = 32752 or OBJECT or PING
        private val types = mapOf("other" to 16, "dtd" to 16, "xbl" to 16, "script" to 32,
            "image" to 64, "background" to 64, "stylesheet" to 128, "css" to 128, "subdocument" to 256, "frame" to 256,
            "document" to 512, "doc" to 512, "media" to 1024, "font" to 2048, "popup" to POPUP,
            "websocket" to 8192, "xmlhttprequest" to 16384, "xhr" to 16384, "object" to OBJECT, "ping" to PING)
        private val pageTypes = mapOf("jsinject" to INLINE_SCRIPT, "elemhide" to ELEMENT_HIDE, "ehide" to ELEMENT_HIDE,
            "generichide" to GENERIC_HIDE, "ghide" to GENERIC_HIDE, "genericblock" to GENERIC_BLOCK, "urlblock" to URL_BLOCK,
            "content" to CONTENT)
        private val strictFirst = setOf("strict-first-party", "strict1p", "~strict-third-party", "~strict3p")
        private val strictThird = setOf("strict-third-party", "strict3p", "~strict-first-party", "~strict1p")

        /** A regex may contain a dollar anchor before its closing slash. */
        fun optionStart(line: String): Int {
            val start = if (line.startsWith("@@")) 2 else 0
            if (line.getOrNull(start) == '/') {
                var escaped = false
                for (i in start + 1 until line.length) {
                    if (escaped) { escaped = false; continue }
                    if (line[i] == '\\') { escaped = true; continue }
                    if (line[i] == '/' && (i == line.lastIndex || line[i + 1] == '$')) return if (i == line.lastIndex) -1 else i + 1
                }
            }
            return line.indexOf('$', start)
        }

        fun parse(raw: String, trusted: Boolean = false): NetworkRule? {
            val line = raw.trim()
            if (line.isEmpty() || line[0] in "![" || '\n' in line || '\r' in line) return null
            if (line.startsWith("127.0.0.1 ") || line.startsWith("0.0.0.0 ")) {
                val host = line.substringAfter(' ').trim().substringBefore(' ')
                return if (host.isEmpty() || host == "localhost") null else NetworkRule("||" + host + "^")
            }
            val exception = line.startsWith("@@")
            val options = optionStart(line)
            val rawPattern = line.substring(if (exception) 2 else 0, if (options < 0) line.length else options)
            val regexBody = FilterSyntax.regexBody(rawPattern)
            // Preserve conventional slash-delimited URL path fragments such as /ads/.
            val isRegex = regexBody != null && regexBody.any { it in "\\^$+?()[{*|" }
            val pattern = if (isRegex) regexBody!! else rawPattern
            if (!isRegex && pattern.any(Char::isWhitespace)) return null
            var flags = if (exception) 1 else 0
            var include = 0
            var exclude = 0
            var document = false
            var important = false
            var matchCase = false
            var domains: List<String>? = null
            var to: List<String>? = null
            var deny: List<String>? = null
            var methods: List<String>? = null
            var action = FilterAction.BLOCK
            var argument = ""
            val modifiers = if (options < 0) emptyList() else FilterSyntax.split(line.substring(options + 1), ',')
            for (token in modifiers) {
                val name = token.substringBefore('=')
                val value = token.substringAfter('=', "")
                val positive = !name.startsWith('~')
                val type = types[name.removePrefix("~")]
                val page = pageTypes[name]
                when {
                    type != null -> {
                        if (positive) include = include or type else exclude = exclude or type
                        if (type == FilterRequestTypes.DOCUMENT && positive) document = true
                    }
                    page != null && exception -> flags = flags or page
                    name == "all" -> { include = ALL_TYPES; document = true }
                    name == "third-party" || name == "3p" || name == "~first-party" || name == "~1p" -> flags = flags or 2
                    name == "~third-party" || name == "~3p" || name == "first-party" || name == "1p" -> flags = flags or 4
                    name in strictFirst -> flags = flags or STRICT_FIRST
                    name in strictThird -> flags = flags or STRICT_THIRD
                    name == "important" -> important = true
                    name == "match-case" -> matchCase = true
                    name == "domain" || name == "from" -> domains = FilterSyntax.split(value, '|')
                    name == "to" -> to = FilterSyntax.split(value, '|')
                    name == "denyallow" -> deny = FilterSyntax.split(value, '|')
                    name == "method" -> methods = value.uppercase().split('|')
                    name in HttpModifier.names -> {
                        if (action != FilterAction.BLOCK && action != FilterAction.HTTP) return null
                        action = FilterAction.HTTP
                    }
                    name in setOf("redirect", "redirect-rule", "rewrite", "removeparam", "queryprune", "empty") -> {
                        if (action != FilterAction.BLOCK) return null
                        action = when (name) {
                            "redirect-rule" -> FilterAction.REDIRECT_IF_BLOCKED
                            "removeparam", "queryprune" -> FilterAction.REMOVE_PARAM
                            else -> FilterAction.REDIRECT
                        }
                        argument = if (name == "empty") "nooptext" else value.removePrefix("abp-resource:")
                    }
                    name.isNotEmpty() && name.all { it == '_' } -> Unit
                    else -> return null
                }
            }
            if (listOfNotNull(domains, to, deny, methods).any { it.any(String::isBlank) }) return null
            if (deny != null && (to != null || pattern.startsWith('|') || deny.any { it.startsWith('~') || '*' in it })) return null
            if (!exception && action in setOf(FilterAction.REDIRECT, FilterAction.REDIRECT_IF_BLOCKED) &&
                !moe.via.browser.feature.adblock.AdblockRedirects.supported(argument)) return null
            val accepted = if (include == 0 && exclude != 0) ALL_TYPES else include
            if (exclude != 0 && accepted and exclude.inv() == 0) return null
            if (pattern.isEmpty() && modifiers.isEmpty()) return null
            val http = if (action == FilterAction.HTTP) {
                if (flags and PAGE_TYPES != 0) return null
                HttpModifier.parse(modifiers, exception, trusted, matchCase) ?: return null
            } else null
            val rule = NetworkRule(pattern.takeIf(String::isNotEmpty), flags or (accepted and exclude.inv()), domains, document,
                important, matchCase, to, deny, methods, action, argument, isRegex, http)
            if (isRegex && rule.expression == null) return null
            rule.sourceText = line
            return rule
        }
    }
}
