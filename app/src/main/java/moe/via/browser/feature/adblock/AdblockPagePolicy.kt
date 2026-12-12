package moe.via.browser.feature.adblock

import android.webkit.WebView
import android.webkit.WebResourceResponse

object AdblockPagePolicy {
    private const val STYLESHEET = "via_inject_blocker.css"

    /** Providers without document-start injection can still apply filters in the page's head phase. */
    fun head(view: WebView, url: String): String {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return ""
        val engine = AdblockEngine.get(view.context)
        if (!engine.enabled(url)) return ""
        val late = moe.via.browser.webview.bridge.NativePageBridge.deferredFilters(view)
        if (late.isEmpty()) return ""
        // Keep plain CSS independent of the JavaScript syntax supported by older system WebViews.
        view.evaluateJavascript(late, null)
        val cssUrl = android.net.Uri.parse(url).buildUpon().encodedPath("/" + STYLESHEET).clearQuery().fragment(null).build()
        return "(function(){if(!document.head || document.getElementById('via_inject_css_blocker'))return;" +
            "var el=document.createElement('link');el.id='via_inject_css_blocker';el.rel='stylesheet';el.href=" +
            org.json.JSONObject.quote(cssUrl.toString()) + ";document.head.appendChild(el);})();"
    }

    /** ua.E0 serves this URL before request blocking, without rechecking the page switch. */
    fun response(view: WebView, url: String, pageUrl: String): WebResourceResponse? {
        if (!url.endsWith(STYLESHEET)) return null
        val css = AdblockEngine.get(view.context).css(pageUrl)
        if (css.isEmpty()) return WebResourceResponse("text/plain", "UTF-8", byteArrayOf().inputStream())
        return WebResourceResponse("text/css", "UTF-8", css.byteInputStream()).apply {
            responseHeaders = mapOf("Cache-Control" to "no-cache", "Access-Control-Allow-Origin" to "*", "Content-Type" to "text/css")
        }
    }

}
