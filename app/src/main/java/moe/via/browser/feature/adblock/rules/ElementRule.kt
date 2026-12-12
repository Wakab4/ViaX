package moe.via.browser.feature.adblock.rules

import org.json.JSONArray

/** Cosmetic filters keep their original selector and declaration for exact exception matching. */
internal data class ElementRule(override val scope: PageScope, val selector: String, val style: String,
    val extended: Boolean, val exception: Boolean) : ScopedFilter {
    val key get() = Triple(selector, style, extended)

    companion object {
        private const val HIDE = "display:none!important"
        private val marker = Regex("""#(@?)(\$\?|\?|\$)?#""")
        private val externalStyle = Regex("""(?:url|(?:-webkit-)?image-set|expression)\s*\(|@import|-moz-binding""", RegexOption.IGNORE_CASE)
        private val escape = Regex("""\\([\da-fA-F]{1,6})\s?|\\(.)""")
        private val comments = Regex("""/\*[\s\S]*?\*/""")
        fun safeStyle(value: String): Boolean {
            val decoded = if ('\\' in value) escape.replace(value) {
                it.groups[1]?.value?.toInt(16)?.takeIf { code -> code in 1..0x10ffff }
                    ?.let { code -> String(Character.toChars(code)) } ?: it.groupValues[2]
            } else value
            return !externalStyle.containsMatchIn(if ("/*" in decoded) comments.replace(decoded, "") else decoded)
        }
        private val procedural = Regex(""":(?:contains|has-text|if|if-not|matches-css(?:-before|-after)?|matches-attr|matches-property|matches-path|min-text-length|upward|nth-ancestor|xpath|others|remove|style|remove-attr|remove-class|watch-attr)\(""", RegexOption.IGNORE_CASE)
        fun hasMarker(raw: String) = marker.containsMatchIn(raw)
        private fun topLevelDelimiter(text: String, delimiters: String): Int {
            var quote = ' '; var depth = 0; var escaped = false
            for ((i, c) in text.withIndex()) {
                if (escaped) { escaped = false; continue }
                if (c == '\\') { escaped = true; continue }
                if (quote != ' ') { if (c == quote) quote = ' '; continue }
                when (c) {
                    '\'', '"' -> quote = c
                    '[', '(' -> depth++
                    ']', ')' -> depth--
                    else -> if (depth == 0 && c in delimiters) return i
                }
            }
            return -1
        }
        fun parse(raw: String): ElementRule? {
            val found = marker.find(raw) ?: return null
            val scope = PageScope.parse(raw.substring(0, found.range.first)) ?: return null
            val kind = found.groupValues[2]
            var selector = raw.substring(found.range.last + 1).trim()
            var style = HIDE
            if ('$' in kind) {
                val brace = topLevelDelimiter(selector, "{};")
                if (brace <= 0 || selector[brace] != '{' || !selector.endsWith('}')) return null
                style = selector.substring(brace + 1, selector.lastIndex).trim()
                selector = selector.substring(0, brace).trim()
            }
            if (selector.isEmpty() || selector.startsWith('^') || selector.startsWith("+js(") || '\n' in selector ||
                '\r' in selector || topLevelDelimiter(selector, "{};") >= 0 || style.isBlank()) return null
            val group = '$' in kind && (selector.startsWith("@media ", true) || selector.startsWith("@supports ", true))
            if (selector.startsWith('@') && !group || !group && topLevelDelimiter(style, "{}") >= 0) return null
            if (!safeStyle(style) || ":style(" in selector && !safeStyle(selector.substringAfter(":style("))) return null
            return ElementRule(scope, selector, style, '?' in kind || procedural.containsMatchIn(selector),
                found.groupValues[1].isNotEmpty())
        }
    }
}

internal class ElementRuleIndex(private val chromiumMajor: Int) {
    private val index = PageRuleIndex<ElementRule>()
    private data class Key(val url: String, val skipGeneric: Boolean)
    private data class Styles(val css: String, val extended: JSONArray)
    private val recent = android.util.LruCache<Key, Styles>(8)
    fun add(rule: ElementRule) { index.add(rule); if (recent.size() != 0) recent.evictAll() }
    fun remove(rule: ElementRule) { index.remove(rule); recent.evictAll() }

    private fun active(url: String, skipGeneric: Boolean): List<ElementRule> {
        val rules = index.applicable(url)
        val exceptions = rules.asSequence().filter { it.exception }.map { it.key }.toHashSet()
        return rules.filter { !it.exception && (!skipGeneric || !it.scope.generic) && it.key !in exceptions }.distinctBy { it.key }
    }

    private fun needsEngine(rule: ElementRule) = rule.extended || chromiumMajor < 105 && ":has(" in rule.selector
    private fun styles(url: String, skipGeneric: Boolean): Styles {
        val key = Key(url, skipGeneric)
        recent.get(key)?.let { return it }
        val (procedural, native) = active(url, skipGeneric).partition(::needsEngine)
        val css = native.groupBy { it.style }.entries.joinToString("\n") { (style, rules) ->
            // An unsupported selector invalidates its CSS rule, not its neighbours.
            rules.joinToString("\n") { it.selector + "{" + style + "}" }
        }
        val extended = JSONArray().apply { procedural.forEach { put(JSONArray().put(it.selector).put(it.style)) } }
        return Styles(css, extended).also { recent.put(key, it) }
    }
    fun css(url: String, skipGeneric: Boolean) = styles(url, skipGeneric).css
    fun extended(url: String, skipGeneric: Boolean) = styles(url, skipGeneric).extended
}
