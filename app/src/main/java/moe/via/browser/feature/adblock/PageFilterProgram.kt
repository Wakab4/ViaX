package moe.via.browser.feature.adblock

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.JavaScriptExecutionWorld
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

internal object PageFilterProgram {
    @Volatile private var source: String? = null

    fun install(view: WebView, key: String): ScriptHandler? {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)) {
            val world = WebViewCompat.getExecutionWorld(view, JavaScriptExecutionWorld.PAGE_WORLD_NAME)
            return WebViewCompat.addJavaScriptOnEvent(view, program(view, key), WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                setOf("*"), world)
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return null
        return WebViewCompat.addDocumentStartJavaScript(view, program(view, key), setOf("*"))
    }
    fun program(view: WebView, key: String, injectNativeCss: Boolean = true): String {
        fun read(name: String) = view.context.assets.open("$name.js").bufferedReader().use { it.readText() }.trimEnd().removeSuffix(";")
        val script = source ?: run {
            val modules = listOf("property-filters", "json-filters", "request-filters", "dom-filters", "service-filters", "extended-css")
            val program = read("adblock/page-filters") + "(FILTER_KEY,[" +
                read("web/webrtc-protection") + "," + modules.joinToString(",") { read("adblock/$it") } + "]," + read("web/fingerprint-protection")
            source = program
            program
        }
        return script.replaceFirst("FILTER_KEY", JSONObject.quote(key)) + "," + injectNativeCss + ");"
    }
}
