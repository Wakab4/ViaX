package moe.via.browser.feature.adblock.rules

import java.util.regex.Pattern

/** AdGuard uses /expression/replacement/flags with escaped separators and capture references. */
internal class TextReplacement(argument: String) {
    private val pattern: Pattern
    private val replacement: String
    private val global: Boolean

    init {
        require(argument.startsWith('/'))
        var offset = 1
        fun part(): String {
            val start = offset
            while (offset < argument.length) {
                when (argument[offset++]) {
                    '\\' -> offset++
                    '/' -> return HttpModifier.unescape(argument.substring(start, offset - 1)).replace("\\/", "/")
                }
            }
            throw IllegalArgumentException("Missing replacement delimiter")
        }
        val expression = part()
        replacement = part()
        val flags = argument.substring(offset)
        require(expression.isNotEmpty() && flags.all { it in "gimsu" })
        global = 'g' in flags
        var options = 0
        if ('i' in flags) options = options or Pattern.CASE_INSENSITIVE
        if ('m' in flags) options = options or Pattern.MULTILINE
        if ('s' in flags) options = options or Pattern.DOTALL
        pattern = Pattern.compile(expression, options)
    }

    fun apply(text: String): String {
        val matches = pattern.matcher(text)
        if (!matches.find()) return text
        val result = StringBuffer()
        try {
            do {
                matches.appendReplacement(result, replacement)
                if (result.length > LIMIT) return text
            } while (global && matches.find())
            matches.appendTail(result)
        } catch (_: IllegalArgumentException) {
            return text
        } catch (_: IndexOutOfBoundsException) {
            return text
        }
        return if (result.length > LIMIT) text else result.toString()
    }

    companion object {
        const val LIMIT = 10 * 1024 * 1024
    }
}
