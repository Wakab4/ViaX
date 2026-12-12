package moe.via.browser.feature.adblock

import moe.via.browser.R
import moe.via.browser.core.localization.SettingsContext

import android.content.Context
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import moe.via.browser.feature.adblock.rules.NetworkRule
import moe.via.browser.ui.theme.palette
import java.net.URLEncoder

object AdblockResponses {
    private val gif = Base64.decode("R0lGODlhAQABAID/AMDAwAAAACH5BAEAAAAALAAAAAABAAEAAAICRAEAOw==", Base64.DEFAULT)
    @Volatile private var template: String? = null
    private val placeholder = Regex("\\{\\{(\\w+)\\}\\}")
    fun response(context: Context, request: WebResourceRequest, rule: NetworkRule): WebResourceResponse {
        val local = if (rule.action == moe.via.browser.feature.adblock.rules.FilterAction.REDIRECT ||
            rule.action == moe.via.browser.feature.adblock.rules.FilterAction.REDIRECT_IF_BLOCKED)
                AdblockRedirects.response(context, rule.argument, request.requestHeaders.entries.firstOrNull { it.key.equals("Range", true) }?.value)
            else null
        val response = local ?: when (FilterRequestTypes.of(request)) {
            FilterRequestTypes.DOCUMENT -> WebResourceResponse("text/html", "UTF-8",
                document(context, request.url.toString(), rule.text()).byteInputStream())
            32 -> WebResourceResponse("application/javascript", "UTF-8", byteArrayOf().inputStream())
            128 -> WebResourceResponse("text/css", "UTF-8", byteArrayOf().inputStream())
            64 -> WebResourceResponse("image/gif", null, gif.inputStream())
            else -> WebResourceResponse("text/plain", "UTF-8", byteArrayOf().inputStream())
        }
        response.responseHeaders = response.responseHeaders.orEmpty() +
            mapOf("Cache-Control" to "no-store", "Access-Control-Allow-Origin" to "*")
        return response
    }
    fun document(context: Context, url: String, rule: String): String {
        val html = template ?: context.assets.open("adblock/blocked.html").bufferedReader().use { it.readText().trimEnd() }.also { template = it }
        val night = context.palette.night
        val strings = SettingsContext.wrap(context)
        val values = mapOf(
            "blocked_notice" to escape(strings.getString(R.string.ui_adblock_blocked_page)),
            "blocked_rule" to escape(strings.getString(R.string.ui_adblock_blocked_rule)),
            "continue_label" to escape(strings.getString(R.string.ui_adblock_continue)),
            "title" to escape(AdblockNavigationState.host(url)), "background" to if (night) "#000" else "#fff",
            "text" to if (night) "#fff" else "#000", "code" to if (night) "#303030" else "#e0e0e6",
            "url" to escape(url), "rule" to escape(rule), "continue" to escape("v://blocker/jump?url=" + URLEncoder.encode(url, "UTF-8")))
        return placeholder.replace(html) { match -> values.getValue(match.groupValues[1]) }
    }
    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
