package moe.via.browser.webview.compat

import android.webkit.WebView

/** e8.y0.o deletes peer-connection constructors at page start, without changing media APIs. */
internal object NativeWebRtcPolicy {
    @Volatile private var source: String? = null
    fun started(view: WebView, url: String, disabled: Boolean) {
        if (!disabled || !url.startsWith("http")) return
        val script = source ?: view.context.assets.open("web/webrtc-protection.js").bufferedReader().use { it.readText() }
            .trimEnd().removeSuffix(";").also { source = it }
        view.evaluateJavascript("$script({plan:{webrtc:true}});", null)
    }
}
