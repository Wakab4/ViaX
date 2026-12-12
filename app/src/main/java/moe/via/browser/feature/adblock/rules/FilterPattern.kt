package moe.via.browser.feature.adblock.rules

/** A domain anchor may start only at a hostname label. A separator also matches the end of a URL. */
object FilterPattern {
    private fun separator(char: Char) = char !in 'a'..'z' && char !in 'A'..'Z' && char !in '0'..'9' && char !in "_-.%"
    fun matches(content: String, url: String): Boolean {
        val atHost = content.startsWith("||")
        val atStart = content.startsWith('|')
        if (!atStart && content.none { it in "*^|" }) return url.contains(content)
        val body = (if (atHost) content.substring(2) else content.removePrefix("|")).removeSuffix("|")
        val tail = if (content.endsWith('|') || content.endsWith('*')) "" else "*"
        val pattern = (if (atStart || content.startsWith('*')) "" else "*") + body + tail
        if (!atHost) return matchesFrom(pattern, url, 0)
        val scheme = url.indexOf("://")
        if (scheme < 0) return false
        val authority = scheme + 3
        val end = url.indexOfAny(charArrayOf('/', '?', '#'), authority).takeIf { it >= 0 } ?: url.length
        val start = maxOf(authority, url.lastIndexOf('@', end - 1) + 1)
        val port = if (url.getOrNull(start) == '[') url.indexOf(']', start).let { if (it < 0) end else it + 1 }
            else url.indexOf(':', start).takeIf { it in start until end } ?: end
        val host = url.substring(start, port)
        val boundary = body.indexOfAny(charArrayOf('^', '/', ':', '?', '#')).takeIf { it >= 0 } ?: body.length
        val hostPattern = body.substring(0, boundary) + if (boundary == body.length) tail else ""
        val remainder = body.substring(boundary) + tail
        for (label in FilterUrls.suffixes(host)) {
            if (matchesFrom(hostPattern, label, 0) && matchesFrom(remainder, url, port)) return true
        }
        return false
    }
    private fun matchesFrom(pattern: String, url: String, start: Int): Boolean {
        var input = start; var token = 0; var star = -1; var retry = -1
        while (input < url.length) {
            val char = pattern.getOrNull(token)
            when {
                char != null && (char == url[input] || char == '^' && separator(url[input])) -> { input++; token++ }
                char == '*' -> { star = token++; retry = input }
                star >= 0 -> { token = star + 1; input = ++retry }
                else -> return false
            }
        }
        while (pattern.getOrNull(token) == '*' || pattern.getOrNull(token) == '^') token++
        return token == pattern.length
    }
    fun tokens(content: String?): Sequence<String> = sequence {
        if (content == null) return@sequence
        var start = content.indexOf("://").let { if (it < 0) 0 else it + 3 }
        val end = content.indexOf('$', start).takeIf { it >= 0 } ?: content.length
        while (start <= end - 5) {
            var offset = 0
            while (offset < 5 && content[start + offset] !in "@|*^") offset++
            if (offset < 5) start += offset + 1 else { yield(content.substring(start, start + 5)); start++ }
        }
    }
}
