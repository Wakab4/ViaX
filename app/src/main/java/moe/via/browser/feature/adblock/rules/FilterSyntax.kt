package moe.via.browser.feature.adblock.rules

/** Keep separators inside regular expressions and escaped option values. */
internal object FilterSyntax {
    fun split(text: String, separator: Char): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        var escaped = false
        var expression = false
        var bracket = false
        for (i in text.indices) {
            val c = text[i]
            if (escaped) { escaped = false; continue }
            if (c == '\\') { escaped = true; continue }
            if (expression) {
                if (c == '[') bracket = true else if (c == ']') bracket = false
                else if (c == '/' && !bracket) expression = false
            } else if (c == '/' && (i == start || text[i - 1] in "=~|" ||
                    text[i - 1] == ':' && text.startsWith("header=", start))) expression = true
            else if (c == separator) { parts.add(text.substring(start, i)); start = i + 1 }
        }
        parts.add(text.substring(start))
        return parts
    }

    fun regexBody(value: String): String? = value.takeIf { it.length >= 2 && it.first() == '/' && it.last() == '/' }
        ?.substring(1, value.lastIndex)

    fun scopeMatches(host: String?, entries: List<String>?): Boolean {
        if (entries.isNullOrEmpty()) return true
        var includes = false
        var matched = false
        for (scope in entries) {
            if (scope.startsWith('~')) { if (FilterUrls.inScope(host, scope.substring(1))) return false }
            else { includes = true; if (FilterUrls.inScope(host, scope)) matched = true }
        }
        return !includes || matched
    }
}
