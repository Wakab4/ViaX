package moe.via.browser.browser.ui.menu.customize

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import moe.via.browser.R
import moe.via.browser.browser.ui.menu.MenuPreferences
import moe.via.browser.feature.settings.pages.SettingsRecordPage
import moe.via.browser.ui.components.NativeToolbarTap
import moe.via.browser.ui.components.PageScaffold
import moe.via.browser.ui.components.addResetAction
import moe.via.browser.ui.theme.ThemedActivity

class MenuCustomizationFragment : SettingsRecordPage() {
    private var model: MenuCustomizationModel? = null
    private var list: MenuCustomizationList? = null
    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = requireActivity() as ThemedActivity
        val value = MenuCustomizationModel(MenuPreferences(activity.getSharedPreferences("browser", android.content.Context.MODE_PRIVATE)))
        val content = MenuCustomizationList(activity, value)
        model = value; list = content
        return PageScaffold(activity, getString(R.string.ref_menu_customize), ::closePage, appliesWindowInsets).also { page ->
            page.addResetAction(R.string.ref_menu_reset_message) { value.reset(); content.refresh() }
            page.showContent(content.view, content.view); NativeToolbarTap.bind(page.toolbar) { content.view.smoothScrollToPosition(0) }
        }.root
    }
    override fun onHiddenChanged(hidden: Boolean) { super.onHiddenChanged(hidden); if (hidden) model?.save() }
    override fun onPause() { model?.save(); super.onPause() }
    override fun onDestroyView() { list?.close(); list = null; model = null; super.onDestroyView() }
}
