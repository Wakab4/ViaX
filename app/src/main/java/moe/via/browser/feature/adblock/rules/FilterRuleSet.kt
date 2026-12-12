package moe.via.browser.feature.adblock.rules

/** x4.a owns mutable request and element indexes with an explicit bulk loading phase. */
internal class FilterRuleSet(chromiumMajor: Int) {
    private val network = NetworkRuleIndex()
    private val elements = ElementRuleIndex(chromiumMajor)
    private val scripts = ScriptletIndex()

    fun load(rules: List<FilterRule>) = rules.forEach(::add)
    @Synchronized fun add(rule: FilterRule) = when (rule) {
        is FilterRule.Network -> network.add(rule.value)
        is FilterRule.DisabledNetwork -> network.disable(rule.value)
        is FilterRule.Element -> elements.add(rule.value)
        is FilterRule.Scriptlet -> scripts.add(rule.value)
    }
    @Synchronized fun remove(rule: FilterRule) = when (rule) {
        is FilterRule.Network -> network.remove(rule.value)
        is FilterRule.DisabledNetwork -> network.enable(rule.value)
        is FilterRule.Element -> elements.remove(rule.value)
        is FilterRule.Scriptlet -> scripts.remove(rule.value)
    }
    @Synchronized fun match(url: String, origin: String?, types: Int, method: String = "GET", skipGeneric: Boolean = false) =
        network.match(url, origin, types, method, skipGeneric)
    @Synchronized fun css(url: String, skipGeneric: Boolean) = elements.css(url, skipGeneric)
    @Synchronized fun extended(url: String, skipGeneric: Boolean) = elements.extended(url, skipGeneric)
    @Synchronized fun cleanUrl(url: String, origin: String?, types: Int, method: String) = network.cleanUrl(url, origin, types, method)
    @Synchronized fun has(action: FilterAction) = network.has(action)
    @Synchronized fun hasPopups() = network.popupCount > 0
    @Synchronized fun scriptlets(url: String) = scripts.forPage(url)
    companion object { fun valid(line: String) = FilterRule.parse(line, trusted = true) != null }
}
