package moe.via.browser.feature.pageinfo

import moe.via.browser.R

import moe.via.browser.ui.message.BrowserMessages

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.theme.ThemedActivity

class PageDataDialogs(private val activity: Activity) {
    private val dialogs = (activity as? ThemedActivity)?.dialogScope ?: DialogScope()
    fun certificate(view: WebView) {
        dialogs.show(BrowserDialog(activity, activity.getString(R.string.ui_certificate_info), CertificateDetails.text(activity, view.certificate)).positive(activity.getString(android.R.string.ok)))
    }
    fun cookies(url: String) {
        val host = Uri.parse(url).host ?: return
        val cookies = CookieManager.getInstance().getCookie(url).orEmpty()
        val dialog = BrowserDialog(activity, activity.getString(R.string.ui_host_cookies, host), cookies.ifEmpty { activity.getString(R.string.ui_no_cookies) })
        if (cookies.isEmpty()) dialog.positive(activity.getString(android.R.string.ok))
        else dialog.positive(activity.getString(android.R.string.copy)) { copy(cookies); true }.negative()
            .neutral(activity.getString(R.string.ref_adblock_page_delete)) {
                SiteCookies.clear(url) { if (!activity.isDestroyed) BrowserMessages.show(activity, activity.getString(R.string.ui_host_cookies_cleared, host)) }
                true
            }
        dialogs.show(dialog)
    }
    fun copy(value: String) { activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.ui_clipboard_text), value)) }
}
