package moe.via.browser.feature.download.panel

import moe.via.browser.browser.ui.chrome.BrowserChrome

/** Owns only the native popup's page focus/blur policy, restoring the same views on release. */
internal class DownloadPanelEffects(private val chrome: BrowserChrome) : AutoCloseable {
    private var focusLease: AutoCloseable? = chrome.retainPageFocusBlock()
    fun update(geometry: DownloadPanelGeometry, anchored: Boolean = true) {
        chrome.externalPanel(if (!anchored) null else if (geometry.top) android.view.Gravity.TOP else android.view.Gravity.BOTTOM, true)
    }
    override fun close() {
        focusLease?.close(); focusLease = null
        chrome.externalPanel(null)
    }
}
