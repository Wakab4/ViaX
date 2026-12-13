package moe.via.browser.feature.adblock

import android.content.Context
import android.webkit.WebResourceRequest
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.storage.preferences.BrowserSettings
import moe.via.browser.feature.adblock.data.NativeCustomFilterSource
import moe.via.browser.feature.adblock.data.NativeFilterRuleSources
import moe.via.browser.feature.adblock.rules.CustomRuleFiles
import moe.via.browser.feature.adblock.rules.FilterRuleSet
import moe.via.browser.feature.adblock.rules.NetworkRule
import moe.via.browser.feature.adblock.rules.FilterAction
import org.json.JSONObject
import moe.via.browser.feature.site.SiteDecision
import moe.via.browser.feature.site.SiteFeature
import moe.via.browser.feature.site.data.SiteSettingsRepository

/** Existing pages keep a complete set of rules while subscriptions are being rebuilt. */
class AdblockEngine private constructor(private val context: Context) {
    private val settings = BrowserSettings(context)
    private val sites = SiteSettingsRepository(context)
    private val provenance = moe.via.browser.feature.adblock.data.FilterProvenance(context)
    private val custom = NativeCustomFilterSource(CustomRuleFiles.file(context), provenance)
    private val chromiumMajor = android.webkit.WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull() ?: 0
    @Volatile private var current: FilterRuleSet? = null
    private var builtin = settings.preferences.builtinFilters

    @Synchronized fun reload() {
        val rules = FilterRuleSet(chromiumMajor)
        rules.load(custom.load())
        if (builtin) rules.load(NativeFilterRuleSources.builtin(context))
        FilterSubscriptions(context).use { subscriptions ->
            subscriptions.all().filter { it.enabled }.forEach { entry ->
                entry.filePath?.let { rules.load(NativeFilterRuleSources.file(java.io.File(it), provenance.expected(entry.url))) }
            }
        }
        current = rules
    }
    private fun loaded(): FilterRuleSet = current ?: synchronized(this) {
        current ?: run { reload(); checkNotNull(current) }
    }
    @Synchronized fun useBuiltin(enabled: Boolean) {
        if (builtin == enabled) return
        builtin = enabled
        reload()
    }
    internal fun customText() = custom.text()
    @Synchronized internal fun containsCustom(raw: String): Boolean { loaded(); return custom.contains(raw) }
    @Synchronized internal fun replaceCustom(raw: String): Boolean = custom.replace(raw).also { if (it) reload() }
    @Synchronized internal fun saveEditorRules(raw: String): Boolean {
        val previous = custom.text()
        if (!custom.replace(raw)) return false
        provenance.approveEditor(previous, raw)
        reload()
        return true
    }
    @Synchronized internal fun addCustom(raw: String): Boolean {
        val rules = loaded()
        val rule = custom.add(raw) ?: return false
        rules.add(rule)
        return true
    }
    @Synchronized internal fun removeCustom(raw: String): Boolean {
        val rules = loaded()
        val rule = custom.remove(raw) ?: return false
        rules.remove(rule)
        return true
    }
    fun enabled(url: String) = sites.resolve(url, SiteFeature.ADBLOCK, settings) == SiteDecision.ALLOW
    internal fun intercept(request: WebResourceRequest, page: String): AdblockResult? {
        if (request.url.scheme == "file" || page.startsWith("file://") || !enabled(page)) return null
        val url = request.url.toString()
        val rules = loaded().request(url, page, FilterRequestTypes.of(request), request.method,
            network(page) && network(url) && FilteredHttp.accepts(request))
        fun block(rule: NetworkRule): AdblockResult {
            BrowserExecutors.persistence.execute { AdblockStatistics.record(settings.values, url) }
            return AdblockResult(AdblockResponses.response(context, request, rule), blocked = true)
        }
        rules.block?.let { return block(it) }
        val plan = rules.http ?: return null
        return FilteredHttp.load(request, plan, ::block)
    }
    private fun exempt(rules: FilterRuleSet, page: String, policy: Int): Boolean =
        rules.match(page, page, FilterRequestTypes.DOCUMENT or policy)?.exception == true
    fun css(url: String): String {
        val rules = current ?: return ""
        return if (!enabled(url) || exempt(rules, url, NetworkRule.ELEMENT_HIDE)) ""
            else rules.css(url, exempt(rules, url, NetworkRule.GENERIC_HIDE))
    }

    fun blocksPopup(origin: String, target: String, method: String): Boolean {
        if (!network(origin) || !network(target) || !enabled(origin)) return false
        val rules = loaded()
        val blocked = !exempt(rules, origin, NetworkRule.URL_BLOCK) &&
            rules.match(target, origin, NetworkRule.POPUP, method, exempt(rules, origin, NetworkRule.GENERIC_BLOCK))?.exception == false
        if (blocked) BrowserExecutors.persistence.execute { AdblockStatistics.record(settings.values, target) }
        return blocked
    }
    fun cleanUrl(url: String, origin: String, type: Int, method: String = "GET"): String {
        if ('?' !in url || !network(url)) return url
        val page = origin.takeIf(::network) ?: url
        val rules = loaded()
        return if (!rules.has(FilterAction.REMOVE_PARAM) || !enabled(page) || exempt(rules, page, NetworkRule.URL_BLOCK)) url
            else rules.cleanUrl(url, page, type, method)
    }
    private fun network(url: String) = url.startsWith("https://", true) || url.startsWith("http://", true)
    internal fun pageRules(documentUrl: String, topPage: String): String {
        val rules = loaded()
        if (!network(topPage) || !enabled(topPage) || documentUrl != topPage && !enabled(documentUrl)) return ""
        fun allowed(policy: Int) = !exempt(rules, topPage, policy) && (documentUrl == topPage || !exempt(rules, documentUrl, policy))
        return JSONObject().apply {
            if (allowed(NetworkRule.INLINE_SCRIPT)) {
                rules.scriptlets(documentUrl).takeIf { it.length() > 0 }?.let { put("scripts", it) }
                val sources = rules.javaScript(documentUrl)
                if (sources.isNotEmpty()) put("javascript", org.json.JSONArray(sources))
            }
            if (allowed(NetworkRule.ELEMENT_HIDE)) {
                val skipGeneric = !allowed(NetworkRule.GENERIC_HIDE)
                rules.extended(documentUrl, skipGeneric).takeIf { it.length() > 0 }?.let { put("extended", it) }
                rules.css(documentUrl, skipGeneric).takeIf(String::isNotEmpty)?.let { put("css", it) }
            }
            if (allowed(NetworkRule.URL_BLOCK)) {
                if (rules.hasPopups()) put("popup", true)
                if (rules.has(FilterAction.REMOVE_PARAM)) put("clean", true)
            }
        }.takeIf { it.length() > 0 }?.toString().orEmpty()
    }
    companion object {
        @Volatile private var instance: AdblockEngine? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: AdblockEngine(context.applicationContext).also { instance = it }
        }
        fun start(context: Context) { val engine = get(context); BrowserExecutors.io.execute { engine.loaded() } }
        fun changed(context: Context) = get(context).reload()
    }
}
