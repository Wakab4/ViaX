package moe.via.browser.feature.adblock.rules

import org.json.JSONArray

/** Subscriptions supply names and arguments. Implementations live in the APK. */
internal data class ScriptletRule(override val scope: PageScope, val name: String, val args: List<String>,
    val exception: Boolean) : ScopedFilter {
    companion object {
        private val commands = """
            abort-current-inline-script abort-on-property-read abort-on-property-write abort-on-stack-trace
            set-constant trusted-set-constant prevent-window-open prevent-addEventListener prevent-setTimeout
            prevent-setInterval adjust-setTimeout adjust-setInterval prevent-requestAnimationFrame prevent-eval-if noeval
            prevent-element-src-loading prevent-innerHTML prevent-navigation prevent-refresh prevent-constructor close-window
            prevent-fetch prevent-xhr json-prune json-prune-fetch-response json-prune-xhr-response xml-prune m3u-prune
            trusted-replace-fetch-response trusted-replace-xhr-response trusted-prune-inbound-object trusted-json-set
            trusted-replace-argument trusted-suppress-native-method trusted-replace-outbound-text evaldata-prune
            remove-node-text trusted-replace-node-text remove-attr remove-class set-attr trusted-set-attr
            trusted-create-element trusted-click-element trusted-dispatch-event hide-in-shadow-dom remove-in-shadow-dom
            inject-css-in-shadow-dom href-sanitizer spoof-css remove-request-query-parameter
            set-cookie set-cookie-reload trusted-set-cookie trusted-set-cookie-reload remove-cookie
            set-local-storage-item set-session-storage-item trusted-set-local-storage-item trusted-set-session-storage-item
            google-ima3 google-ima3-dai googletagservices-gpt googlesyndication-adsbygoogle amazon-apstag gemius
            prevent-fab-3.2.0 prevent-bab prevent-popads-net
        """.trimIndent().split(Regex("\\s+")).toSet()
        private val aliases = mapOf("acs" to "abort-current-inline-script", "acis" to "abort-current-inline-script",
            "abort-current-script" to "abort-current-inline-script", "aopr" to "abort-on-property-read",
            "aopw" to "abort-on-property-write", "aost" to "abort-on-stack-trace", "aeld" to "prevent-addEventListener",
            "addEventListener-defuser" to "prevent-addEventListener", "nowoif" to "prevent-window-open",
            "no-window-open-if" to "prevent-window-open", "window.open-defuser" to "prevent-window-open",
            "set" to "set-constant", "no-fetch-if" to "prevent-fetch", "no-xhr-if" to "prevent-xhr",
            "no-setTimeout-if" to "prevent-setTimeout", "no-setInterval-if" to "prevent-setInterval")

        fun parse(raw: String, trusted: Boolean): ScriptletRule? {
            val marker = listOf("#%#//scriptlet(", "#@%#//scriptlet(", "##+js(", "#@#+js(")
                .map { raw.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return null
            if (marker < 0 || !raw.endsWith(')')) return null
            val body = raw.substring(marker)
            val prefix = when {
                body.startsWith("#%#//scriptlet(") -> "#%#//scriptlet("
                body.startsWith("#@%#//scriptlet(") -> "#@%#//scriptlet("
                body.startsWith("##+js(") -> "##+js("
                body.startsWith("#@#+js(") -> "#@#+js("
                else -> return null
            }
            val scope = PageScope.parse(raw.substring(0, marker)) ?: return null
            val exception = prefix.startsWith("#@")
            val arguments = body.substring(prefix.length, body.length - 1)
            if (arguments.isBlank()) return if (exception) ScriptletRule(scope, "", emptyList(), true) else null
            val fields = arguments(arguments) ?: return null
            val token = fields.first().removePrefix("ubo-").removePrefix("abp-").removeSuffix(".js")
            val name = aliases[token] ?: token
            if (name !in commands || !exception && !trusted && (name.startsWith("trusted-") || scope.generic)) return null
            if (!exception && name == "inject-css-in-shadow-dom" && !ElementRule.safeStyle(fields.getOrNull(1).orEmpty())) return null
            return ScriptletRule(scope, name, fields.drop(1), exception)
        }

        private fun arguments(source: String): List<String>? {
            val fields = mutableListOf<String>()
            var cursor = 0
            do {
                while (source.getOrNull(cursor)?.isWhitespace() == true) cursor++
                val quote = source.getOrNull(cursor)?.takeIf { it == '\'' || it == '"' }
                if (quote != null) cursor++
                val value = StringBuilder()
                while (cursor < source.length) {
                    val ch = source[cursor]
                    if (ch == quote || quote == null && ch == ',') break
                    cursor++
                    if (ch == '\\' && cursor < source.length) {
                        val next = source[cursor]
                        if (next == '\\' || next == '\'' || next == '"' || next == ',') {
                            value.append(next); cursor++; continue
                        }
                    }
                    value.append(ch)
                }
                if (quote != null && source.getOrNull(cursor++) != quote) return null
                fields.add(if (quote == null) value.toString().trim() else value.toString())
                while (source.getOrNull(cursor)?.isWhitespace() == true) cursor++
                if (cursor == source.length) return fields
            } while (source[cursor++] == ',')
            return null
        }
    }
}

internal class ScriptletIndex {
    private val index = PageRuleIndex<ScriptletRule>()
    fun add(rule: ScriptletRule) = index.add(rule)
    fun remove(rule: ScriptletRule) = index.remove(rule)
    fun forPage(url: String): JSONArray {
        val applicable = index.applicable(url)
        val exceptions = applicable.filter { it.exception }
        val calls = linkedSetOf<List<String>>()
        for (rule in applicable) {
            if (rule.exception || exceptions.any { it.name.isEmpty() || it.name == rule.name &&
                    it.args.size <= rule.args.size && it.args == rule.args.take(it.args.size) }) continue
            calls.add(listOf(rule.name) + rule.args)
        }
        return JSONArray().apply { calls.forEach { put(JSONArray(it)) } }
    }
}
