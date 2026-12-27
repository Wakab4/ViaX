package moe.via.browser.feature.settings.skin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import moe.via.browser.R
import moe.via.browser.feature.settings.pages.SettingsRecordPage
import moe.via.browser.ui.components.NativeToolbarTap
import moe.via.browser.ui.components.PageScaffold
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.components.touchFeedback
import moe.via.browser.ui.message.BrowserMessages
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette
import moe.via.browser.ui.theme.skin.NativeSkinIcons
import moe.via.browser.ui.theme.skin.SkinIconCatalog

class SkinIconsFragment : SettingsRecordPage() {
    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = requireActivity()
        val page = PageScaffold(activity, getString(R.string.settings_skin_icons), ::closePage, appliesWindowInsets)
        val icons = NativeSkinIcons(activity)
        val columns = (resources.configuration.screenWidthDp / 80).coerceAtLeast(3)

        fun header(title: Int, size: Int) {
            page.body.addView(NativeTypography.text(activity).apply {
                text = "${getString(title)} (${size}x$size)"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(activity.palette.secondary)
                setPadding(0, dp(16), 0, dp(12))
            }, LinearLayout.LayoutParams(-1, -2))
        }

        fun group(items: List<SkinIconCatalog.Icon>, size: Int) {
            for (chunk in items.chunked(columns)) {
                val row = LinearLayout(activity).apply { weightSum = columns.toFloat() }
                for ((name, resource) in chunk) {
                    val cell = NativeTypography.text(activity).apply {
                        val icon = (icons.resolve(resource, name) ?: context.getDrawable(resource))?.mutate()
                        icon?.setBounds(0, 0, dp(size), dp(size))
                        icon?.setTint(context.palette.icon)
                        setCompoundDrawables(null, icon, null, null)
                        compoundDrawablePadding = dp(10)
                        setPadding(dp(4), dp(12), dp(4), dp(10))
                        textSize = 11f
                        gravity = Gravity.CENTER_HORIZONTAL
                        setTextColor(context.palette.secondary)
                        text = name
                        background = activity.touchFeedback()
                        setOnClickListener {
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, name))
                            BrowserMessages.show(activity, R.string.ref_context_action_text_copied)
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
                }
                page.body.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        header(R.string.settings_skin_ui, 88)
        SkinIconCatalog.interfaceGroups.forEach { group(it, 22) }
        header(R.string.settings_skin_menu, 104)
        group(SkinIconCatalog.menu, 26)
        NativeToolbarTap.bind(page.toolbar) { page.scroll.smoothScrollTo(0, 0) }
        page.scroll.isVerticalScrollBarEnabled = false
        page.showContent(bottomInsets = page.scroll)
        return page.root
    }
}
