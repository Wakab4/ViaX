package moe.via.browser.feature.translation

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import moe.via.browser.R
import java.util.UUID
import org.json.JSONObject

/** A single page translation request may ask the browser to offer CSP alternatives. */
class PageTranslationBridge private constructor(private val view: WebView) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var active: Request? = null
    private var translator: TextTranslationRepository? = null
    private var pendingText = false
    private data class Request(val token: String, val url: String?, val edge: Boolean, val fallback: () -> Unit)

    inner class Receiver {
        @JavascriptInterface fun translate(token: String, id: Int, text: String, target: String) {
            val request = active?.takeIf { it.token == token } ?: return
            if (id < 0 || text.length !in 1..4000 || !target.matches(Regex("[a-zA-Z-]{2,16}"))) return
            main.post {
                if (active !== request || view.url != request.url || pendingText) return@post
                pendingText = true
                val backend = translator ?: TextTranslationRepository(request.edge)
                    .also { translator = it }
                backend.translate(text, "auto", target) completed@{ result ->
                    if (active !== request || view.url != request.url) return@completed
                    pendingText = false
                    view.evaluateJavascript("window.__viaxPageTranslation?.receive(" +
                        JSONObject.quote(token) + "," + id + "," +
                        (result?.translated?.let(JSONObject::quote) ?: "null") + ");", null)
                }
            }
        }
        @JavascriptInterface fun fallback(token: String) {
            val request = active?.takeIf { it.token == token } ?: return
            main.post {
                if (active === request && view.url == request.url) {
                    active = null
                    request.fallback()
                }
            }
        }
    }

    private fun inject(script: (String) -> String, edge: Boolean?, fallback: () -> Unit) {
        cancel()
        val request = Request(UUID.randomUUID().toString(), view.url,
            edge ?: TranslationPreferences(view.context).showRegionalProviders, fallback)
        active = request
        view.evaluateJavascript(script(request.token), null)
    }

    private fun cancel() {
        active = null
        pendingText = false
        translator?.close()
        translator = null
    }

    companion object {
        fun install(view: WebView) {
            if (view.getTag(R.id.translation_bridge) != null) return
            val bridge = PageTranslationBridge(view)
            view.setTag(R.id.translation_bridge, bridge)
            view.addJavascriptInterface(bridge.Receiver(), "ViaTranslation")
        }
        fun inject(view: WebView, script: (String) -> String, edge: Boolean? = null, fallback: () -> Unit) {
            (view.getTag(R.id.translation_bridge) as? PageTranslationBridge)?.inject(script, edge, fallback)
        }
        fun navigation(view: WebView) { (view.getTag(R.id.translation_bridge) as? PageTranslationBridge)?.cancel() }
        fun dispose(view: WebView) {
            navigation(view)
            view.removeJavascriptInterface("ViaTranslation")
            view.setTag(R.id.translation_bridge, null)
        }
    }
}
