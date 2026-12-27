package moe.via.browser.feature.home.ui.customize

import moe.via.browser.ui.theme.ThemedActivity

internal object HomeCustomizeEntry {
    const val INITIAL_PAGE = "design.page"
    const val INITIAL_TOOL = "design.tool"
    fun open(activity: ThemedActivity, page: DesignPage? = null, tool: Int = -1) {
        val args = page?.let { android.os.Bundle().apply { putString(INITIAL_PAGE, it.name); putInt(INITIAL_TOOL, tool) } }
        activity.currentRecordStack?.push(HomeCustomizeFragment::class.java, args)
    }
}
