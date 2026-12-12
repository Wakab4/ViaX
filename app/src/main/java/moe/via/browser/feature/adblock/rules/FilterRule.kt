package moe.via.browser.feature.adblock.rules

/** b5.c.v selects element syntax before trying a request rule. */
internal sealed interface FilterRule {
    data class Network(val value: NetworkRule) : FilterRule
    data class DisabledNetwork(val value: NetworkRule) : FilterRule
    data class Element(val value: ElementRule) : FilterRule
    data class Scriptlet(val value: ScriptletRule) : FilterRule

    companion object {
        fun parse(raw: String, trusted: Boolean = false): FilterRule? {
            if (raw.isEmpty() || raw[0] == '!') return null
            if ("#%#" in raw || "#@%#" in raw || "##+js(" in raw || "#@#+js(" in raw)
                return ScriptletRule.parse(raw, trusted)?.let(::Scriptlet)
            if (ElementRule.hasMarker(raw)) return ElementRule.parse(raw)?.let(::Element)
            val options = NetworkRule.optionStart(raw)
            if (options >= 0 && raw.indexOf("badfilter", options) >= 0) {
                val modifiers = FilterSyntax.split(raw.substring(options + 1), ',')
                if ("badfilter" in modifiers) {
                    val rest = modifiers.filterNot { it == "badfilter" }.joinToString(",")
                    val original = raw.substring(0, options) + if (rest.isEmpty()) "" else "$" + rest
                    return NetworkRule.parse(original)?.let(::DisabledNetwork)
                }
            }
            return NetworkRule.parse(raw)?.let(::Network)
        }
    }
}
