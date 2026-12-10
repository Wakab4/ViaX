package moe.via.browser.feature.network

import moe.via.browser.R

import moe.via.browser.ui.message.BrowserMessages

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.webkit.WebView
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.browser.session.BrowserTab
import moe.via.browser.feature.adblock.CustomBlockRules
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.browser.page.WebTouchPoint

class NetworkContextMenu(private val activity: Activity, private val rules: CustomBlockRules,
    private val actions: Actions) {
    private val dialogs = (activity as? ThemedActivity)?.dialogScope ?: DialogScope()
    interface Actions {
        fun open(url: String, selected: Boolean)
        fun download(url: String)
        fun share(url: String)
        fun play(url: String)
        fun clear(tab: BrowserTab)
    }
    fun show(tab: BrowserTab, view: WebView): Boolean {
        if (!NetworkLogPages.isPage(activity, tab.url)) return false
        val hit = view.hitTestResult
        if (hit.type !in setOf(WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) return false
        val url = hit.extra ?: return false
        if (Uri.parse(url).scheme !in setOf("http", "https")) return false
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        choices += activity.getString(R.string.ref_library_open_background) to { actions.open(url, false) }
        choices += activity.getString(R.string.ref_library_open_new_tab) to { actions.open(url, true) }
        val resources = Uri.parse(tab.url).lastPathSegment == "res.html"
        if (!resources) {
            val domain = rules.contains(url, true)
            val link = rules.contains(url, false)
            choices += (if (domain) activity.getString(R.string.ui_network_allow_domain) else activity.getString(R.string.ui_network_block_domain)) to { changeRule(url, true, !domain) }
            choices += (if (link) activity.getString(R.string.ui_network_allow_link) else activity.getString(R.string.ui_network_block_link)) to { changeRule(url, false, !link) }
        } else choices += activity.getString(R.string.ui_play_using_app) to { actions.play(url) }
        choices += activity.getString(R.string.ref_download_manual_accept) to { actions.download(url) }
        choices += activity.getString(R.string.ref_closed_tabs_clear) to {
            dialogs.show(BrowserDialog(activity, activity.getString(R.string.ref_closed_tabs_clear), activity.getString(R.string.ref_closed_tabs_confirm_clear)).positive(activity.getString(android.R.string.ok)) { actions.clear(tab); true }.negative())
        }
        choices += activity.getString(R.string.ref_adblock_page_copy_link) to {
            val value = if (resources) url else url.substringAfter("://")
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.ref_script_resource_url), value))
            toast(activity.getString(R.string.ref_context_action_link_copied))
        }
        choices += activity.getString(R.string.ref_menu_share) to { actions.share(url) }
        val dialog = BrowserDialog(activity).items(choices.map { it.first }) { index -> choices[index].second() }
        WebTouchPoint.last(view)?.let { dialog.anchoredAt(it.x, it.y) }
        dialogs.show(dialog)
        return true
    }
    private fun changeRule(url: String, domain: Boolean, blocked: Boolean) {
        BrowserExecutors.persistence.execute {
            val result = runCatching { rules.set(url, domain, blocked) }
            activity.runOnUiThread {
                if (!activity.isDestroyed) toast(if (result.isFailure) activity.getString(R.string.ref_external_app_failed) else
                    activity.getString(if (blocked) R.string.ui_network_block_added else R.string.ui_network_allow_added,
                        if (domain) Uri.parse(url).host.orEmpty() else url.substringAfter("://")))
            }
        }
    }
    private fun toast(value: String) = BrowserMessages.show(activity, value)
}
