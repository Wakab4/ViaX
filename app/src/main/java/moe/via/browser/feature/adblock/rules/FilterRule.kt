package moe.via.browser.feature.adblock.rules

/** b5.c.v selects element syntax before trying a request rule. */
internal sealed interface FilterRule {
    data class Network(val value: NetworkRule) : FilterRule
    data class DisabledNetwork(val value: NetworkRule) : FilterRule
    data class Element(val value: ElementRule) : FilterRule
    data class Scriptlet(val value: ScriptletRule) : FilterRule
    data class JavaScript(override val scope: PageScope, val code: String, val exception: Boolean) : FilterRule, ScopedFilter

    companion object {
        fun parse(raw: String, trusted: Boolean = false): FilterRule? {
            if (raw.isEmpty() || raw[0] == '!') return null
            if ("#%#" in raw || "#@%#" in raw) {
                val (offset, marker) = raw.findAnyOf(listOf("#%#", "#@%#")) ?: return null
                val code = raw.substring(offset + marker.length).trim()
                if (code.startsWith("//scriptlet(")) return ScriptletRule.parse(raw, trusted)?.let(::Scriptlet)
                if (!trusted || code.isBlank() || code.startsWith("//") || '\n' in code || '\r' in code) return null
                val scope = PageScope.parse(raw.substring(0, offset)) ?: return null
                return JavaScript(scope, code, marker == "#@%#")
            }
            if ("##+js(" in raw || "#@#+js(" in raw)
                return ScriptletRule.parse(raw, trusted)?.let(::Scriptlet)
            if (ElementRule.hasMarker(raw)) return ElementRule.parse(raw)?.let(::Element)
            val options = NetworkRule.optionStart(raw)
            if (options >= 0 && raw.indexOf("badfilter", options) >= 0) {
                val modifiers = FilterSyntax.split(raw.substring(options + 1), ',')
                if ("badfilter" in modifiers) {
                    val rest = modifiers.filterNot { it == "badfilter" }.joinToString(",")
                    val original = raw.substring(0, options) + if (rest.isEmpty()) "" else "$" + rest
                    return NetworkRule.parse(original, trusted)?.let(::DisabledNetwork)
                }
            }
            return NetworkRule.parse(raw, trusted)?.let(::Network)
        }
    }
}
