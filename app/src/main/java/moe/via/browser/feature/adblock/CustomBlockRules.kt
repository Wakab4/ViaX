package moe.via.browser.feature.adblock

import android.content.Context
import android.net.Uri
import java.util.Locale
import moe.via.browser.feature.adblock.rules.FilterUrls
import moe.via.browser.feature.adblock.rules.FilterRule

/** Rules created by the log's block-domain / block-link actions, in Via's custom.txt format. */
class CustomBlockRules(context: Context) {
    private val app = context.applicationContext
    private val engine get() = AdblockEngine.get(app)
    fun text() = engine.customText()
    fun replace(text: String) = engine.replaceCustom(text)
    fun contains(url: String, domain: Boolean) = rule(url, domain)?.let(engine::containsCustom) ?: false
    fun addElement(url: String, selector: String): Boolean {
        val host = FilterUrls.host(url)?.takeIf(String::isNotEmpty) ?: return false
        val line = "$host##$selector"
        if ('\n' in line || '\r' in line || FilterRule.parse(line) !is FilterRule.Element) return false
        return engine.addCustom(line)
    }
    fun set(url: String, domain: Boolean, blocked: Boolean) {
        val value = rule(url, domain) ?: return
        if ('\n' in value || '\r' in value || FilterRule.parse(value) !is FilterRule.Network) return
        if (blocked) engine.addCustom(value) else engine.removeCustom(value)
    }
    private fun rule(url: String, domain: Boolean): String? = if (domain) Uri.parse(url).host?.lowercase(Locale.ROOT)?.let { "||$it^" } else "|$url"
}
