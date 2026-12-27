package moe.via.browser.feature.settings.ui

import moe.via.browser.R
import moe.via.browser.browser.ui.contextmenu.PageContextAction
import moe.via.browser.browser.ui.contextmenu.image.ImageSearchProvider
import moe.via.browser.feature.settings.SettingsItem

internal class LongPressMenuSettingsPage(private val host: SettingsHost) {
    fun rows(): List<SettingsItem> = buildList {
        val hidden = host.preferences.longMenuDisabled
        fun option(id: Int, label: String, icon: Int? = null) {
            add(SettingsItem.toggle(id, label, id !in hidden, iconRes = icon) { enabled ->
                val current = host.preferences.longMenuDisabled
                host.preferences.longMenuDisabled = if (enabled) current - id else current + id
            })
        }
        for ((item, icon) in items) option(item.nativeId, item.label(host.activity), icon)
        add(SettingsItem.section(host.text(R.string.settings_context_image_search)))
        for (provider in ImageSearchProvider.available(host.activity)) option(provider.id, provider.label)
    }

    fun reset() {
        host.preferences.resetLongMenu()
        host.refresh()
    }

    private companion object {
        val items = listOf(
            PageContextAction.BACKGROUND to R.drawable.ref_action_background,
            PageContextAction.NEW_TAB to R.drawable.ref_action_new_tab,
            PageContextAction.IMAGE to R.drawable.ref_action_view_image,
            PageContextAction.SAVE_IMAGE to R.drawable.ref_action_save_image,
            PageContextAction.DOWNLOAD_IMAGE to R.drawable.ref_action_download,
            PageContextAction.COPY_IMAGE to R.drawable.ref_action_copy_image,
            PageContextAction.SHARE_IMAGE to R.drawable.ref_action_share_image,
            PageContextAction.IMAGE_SEARCH to R.drawable.ref_action_search,
            PageContextAction.IMAGE_MODE to R.drawable.ref_ic_menu_image_mode,
            PageContextAction.INFO to R.drawable.ic_settings_about,
            PageContextAction.MARK_AD to R.drawable.ref_ic_menu_adblock,
            PageContextAction.COPY_TEXT to R.drawable.ref_action_copy,
            PageContextAction.FREE_COPY to R.drawable.ref_action_free_copy,
            PageContextAction.SCAN_IMAGE to R.drawable.ref_ic_menu_scan,
            PageContextAction.COPY_LINK to R.drawable.ref_action_link,
            PageContextAction.SHARE_LINK to R.drawable.ref_ic_menu_share
        )
    }
}
