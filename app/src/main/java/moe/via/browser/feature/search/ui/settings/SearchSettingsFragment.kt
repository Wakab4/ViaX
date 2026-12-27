package moe.via.browser.feature.search.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import moe.via.browser.R
import moe.via.browser.feature.internalpages.GeneratedPageDirtyState
import moe.via.browser.feature.search.data.SearchPreferences
import moe.via.browser.feature.settings.SettingsItem
import moe.via.browser.feature.settings.ui.SettingsRowAdapter
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.pages.RecordPageScope
import moe.via.browser.ui.theme.ThemedActivity

class SearchSettingsFragment : SearchRecordPage() {
    private var page: SearchListPage? = null
    private var adapter: SettingsRowAdapter? = null
    private var engineName: String? = null
    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = requireActivity() as ThemedActivity
        return SearchListPage(activity, getString(R.string.ref_search_page_title), appliesWindowInsets, ::closePage).also {
            page = it; adapter = SettingsRowAdapter(activity) {}; it.list.adapter = adapter
        }.root
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) { super.onViewCreated(view, savedInstanceState); refresh() }
    override fun onHiddenChanged(hidden: Boolean) { super.onHiddenChanged(hidden); if (!hidden && view != null) refresh() }
    private fun refresh() { database({ repository.selected().name }) { engineName = it; render() } }
    private val sources = listOf(
        1 to R.string.ref_search_page_favorites,
        2 to R.string.ref_search_page_bookmarks,
        4 to R.string.ref_search_page_tabs,
        8 to R.string.ref_search_page_history,
        SearchPreferences.SEARCH_HISTORY to R.string.ref_search_page_search_history
    )
    private fun render() {
        val mask = preferences.suggestionMask
        adapter?.submit(listOf(
            SettingsItem.link(1, getString(R.string.ref_search_page_engines), engineName.orEmpty()) {
                RecordPageScope.of(this)?.push(SearchEnginesFragment::class.java, null)
            },
            SettingsItem.link(2, getString(R.string.ref_search_page_suggestions),
                sources.filter { mask and it.first != 0 }.joinToString("/") { getString(it.second) }, onClick = ::chooseSuggestions),
            SettingsItem.link(3, getString(R.string.ref_search_page_toolbar), getString(if (preferences.toolbarEnabled) R.string.ref_search_page_enabled else R.string.ref_search_page_disabled)) {
                RecordPageScope.of(this)?.push(SearchToolbarSettingsFragment::class.java, null)
            }
        ))
    }
    private fun chooseSuggestions() {
        val mask = preferences.suggestionMask
        val selected = sources.indices.filterTo(mutableSetOf()) { mask and sources[it].first != 0 }
        dialogs.show(BrowserDialog(requireActivity(), getString(R.string.ref_search_page_suggestions), getString(R.string.ref_search_page_suggestion_hint))
            .multipleChoice(sources.map { getString(it.second) }, selected).positive(getString(android.R.string.ok)) { dialog ->
                preferences.suggestionMask = dialog.selectedIndices.sumOf { sources[it].first }
                GeneratedPageDirtyState.markDirty(GeneratedPageDirtyState.HOME); render(); true
            }.negative())
    }
    override fun onDestroyView() { page?.close(); page = null; adapter = null; super.onDestroyView() }
}
