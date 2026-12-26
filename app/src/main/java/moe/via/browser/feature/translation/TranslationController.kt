package moe.via.browser.feature.translation

import moe.via.browser.R

import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import moe.via.browser.browser.navigation.AddressResolver
import moe.via.browser.feature.translation.ui.TranslationPanel
import moe.via.browser.feature.translation.ui.PageTranslationButton
import moe.via.browser.feature.translation.ui.PageTranslationDialog
import moe.via.browser.browser.session.BrowserTab
import moe.via.browser.ui.theme.window.ChromeLayoutPolicy
import moe.via.browser.ui.theme.window.ChromeMode
import moe.via.browser.ui.components.BrowserMessage
import moe.via.browser.ui.components.ContentOverlay
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.theme.ThemedActivity
import java.util.WeakHashMap

/** Menu, page injection and the text panel share no persistent page or speech state. */
class TranslationController(private val activity: ThemedActivity, private val parent: () -> FrameLayout,
    private val current: () -> BrowserTab?, private val open: (String) -> Unit) {
    private data class Provider(val id: Int, val title: String)
    private val messages = BrowserMessage(activity)
    private val preferences = TranslationPreferences(activity)
    private var panel: TranslationPanel? = null
    private var overlay: ContentOverlay? = null
    private var rebinding = false
    private var disposed = false
    private val translatedPages = WeakHashMap<WebView, Boolean>()
    private var pageButton: PageTranslationButton? = null

    fun translatePage(tab: BrowserTab) {
        if (!network(tab.url)) return
        tab.liveView?.let { startPage(tab, it) }
    }

    private fun startPage(tab: BrowserTab, view: WebView) {
        if (disposed) return
        PageTranslationBridge.inject(view, { token ->
            PageTranslationScripts.inline(activity, preferences.pageTarget, preferences.bilingual, token)
        }, edge = preferences.pageProvider == 0) {
            translatedPages.remove(view)
            selected()
            if (!disposed && current() === tab && tab.liveView === view) showProviders()
        }
        translatedPages[view] = true
        selected()
    }

    private fun configurePage() {
        val tab = current() ?: return
        val view = tab.liveView ?: return
        val url = view.url
        fun stillCurrent() = !disposed && current() === tab && tab.liveView === view && view.url == url
        PageTranslationDialog(activity, preferences, tab.url, restore = {
            if (stillCurrent()) {
                PageTranslationBridge.navigation(view)
                view.evaluateJavascript("window.__viaxPageTranslation?.restore();", null)
                translatedPages.remove(view)
                selected()
            }
        }, translate = {
            if (stillCurrent()) startPage(tab, view)
        }).show()
    }

    fun navigation(view: WebView) {
        translatedPages.remove(view)
        selected()
    }

    fun finished(tab: BrowserTab, view: WebView, url: String) {
        if (disposed || !tab.isCurrent(view) || !AddressResolver.isWebUrl(url)) return
        if (view !in translatedPages && preferences.automatic(url)) startPage(tab, view)
    }

    fun selected() {
        pageButton?.let { (it.parent as? ViewGroup)?.removeView(it) }
        pageButton = null
        if (disposed || current()?.liveView !in translatedPages) return
        pageButton = PageTranslationButton(activity, ::configurePage).also { parent().addView(it) }
    }

    fun showProviders(pageInjection: Boolean = true) {
        val tab = current() ?: return
        if (!network(tab.url)) return
        val choices = buildList {
            if (china() && pageInjection) add(Provider(6, activity.getString(R.string.ui_microsoft_translation)))
            if (china()) add(Provider(1, activity.getString(R.string.ui_baidu_translation)))
            if (pageInjection) add(Provider(4, activity.getString(R.string.ui_google_web_translation)))
            add(Provider(3, activity.getString(R.string.ui_google_translation))); add(Provider(5, activity.getString(R.string.ui_google_text_translation)))
        }
        activity.dialogScope.show(BrowserDialog(activity, activity.getString(R.string.ref_menu_translate)).items(choices.map { it.title }) { index ->
            if (disposed || current() !== tab) return@items
            when (choices[index].id) {
                6 -> inject(tab, true)
                4 -> inject(tab, false)
                1 -> TranslationUrls.baidu(tab.url, locale())?.let(open)
                3 -> TranslationUrls.google(tab.url, locale())?.let(open)
                5 -> showText()
            }
        })
    }

    private fun inject(tab: BrowserTab, edge: Boolean) {
        val view = tab.liveView ?: return
        translatedPages.remove(view)
        selected()
        view.evaluateJavascript("window.__viaxPageTranslation?.restore();", null)
        PageTranslationBridge.inject(view, { token ->
            if (edge) PageTranslationScripts.edge(locale(), token) else PageTranslationScripts.google(locale(), token)
        }) {
            if (!disposed && current() === tab && tab.liveView === view) showProviders(false)
        }
        messages.show(activity.getString(R.string.ref_ai_page_wait))
    }

    fun showText(text: String? = null) {
        if (disposed) return
        panel?.let { it.setInput(text.orEmpty(), translate = true); return }
        val created = TranslationPanel(activity) { close() }
        panel = created
        attach(created)
        if (!text.isNullOrEmpty()) created.setInput(text)
    }

    private fun attach(created: TranslationPanel) {
        val target = parent()
        val spec = ChromeLayoutPolicy.resolve(activity)
        val top = spec.topAnchored
        val shortSide = if (target.width > 0 && target.height > 0) minOf(target.width, target.height)
            else minOf(activity.resources.displayMetrics.widthPixels, activity.resources.displayMetrics.heightPixels)
        val width = if (spec.tablet && spec.mode != ChromeMode.TRADITIONAL)
            minOf(shortSide - activity.dp(96), activity.dp(384)).coerceAtLeast(1) else shortSide
        overlay = ContentOverlay(activity, target) {
            if (!rebinding) { created.dispose(); if (panel === created) panel = null; overlay = null }
        }.apply { show(created.view, width, top, end = true) }
    }

    fun close(): Boolean {
        panel?.hideKeyboard()
        return overlay?.close() == true
    }

    fun rebind() {
        selected()
        val current = panel ?: return
        rebinding = true
        (current.view.parent as? ViewGroup)?.removeView(current.view)
        overlay?.close()
        rebinding = false
        attach(current)
        current.updateGeometry()
        messages.close()
    }

    fun consume(address: String): Boolean {
        if (!isInternal(address)) return false
        val text = runCatching { Uri.parse(address).getQueryParameter("text") }.getOrNull()
        showText(text)
        return true
    }

    private fun network(url: String): Boolean {
        if (AddressResolver.isWebUrl(url)) return true
        messages.show(activity.getString(R.string.ref_download_manual_unsupported))
        return false
    }

    fun dispose() { disposed = true; close(); selected(); translatedPages.clear(); messages.close() }
    private fun china() = preferences.showRegionalProviders
    private fun locale() = preferences.deviceLocaleTag

    companion object {
        private const val PREFIX = "v://translator/translate?text="
        fun isInternal(url: String) = url.startsWith(PREFIX)
    }
}
