package moe.via.browser.feature.search

import moe.via.browser.R

import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import moe.via.browser.feature.search.resolve.SearchUrlResolver
import moe.via.browser.ui.components.BrowserMessage
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.theme.ThemedActivity

/** Clipboard reads happen only after an explicit paste action. */
internal class SearchAddressActions(private val activity: ThemedActivity, private val editor: (String) -> Unit,
    private val submit: (String, Boolean) -> Unit, private val batch: (List<String>) -> Unit) {
    private val messages = BrowserMessage(activity)

    fun show(anchor: View, url: String, internal: Boolean) {
        val copy = url.isNotEmpty() && !internal
        val actions = if (copy) listOf(activity.getString(android.R.string.copy), activity.getString(android.R.string.paste), activity.getString(R.string.ui_paste_go)) else listOf(activity.getString(android.R.string.paste), activity.getString(R.string.ui_paste_go))
        activity.dialogScope.show(BrowserDialog(activity).items(actions) { index ->
            when (actions[index]) {
                activity.getString(android.R.string.copy) -> {
                    activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, url))
                    messages.show(activity.getString(R.string.ref_context_action_link_copied))
                }
                activity.getString(android.R.string.paste) -> clipboard()?.takeIf(String::isNotEmpty)?.let(editor)
                activity.getString(R.string.ui_paste_go) -> clipboard()?.takeIf(String::isNotEmpty)?.let(::pasteAndGo)
            }
        }.anchoredTo(anchor))
    }

    private fun clipboard() = runCatching {
        activity.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.text?.toString()
    }.getOrNull()

    private fun pasteAndGo(text: String) {
        val links = SearchUrlResolver.httpLinks(text)
        when (links.size) {
            0 -> submit(text, false)
            1 -> submit(links.first(), false)
            else -> activity.dialogScope.show(BrowserDialog(activity, activity.getString(R.string.ref_first_run_hint), text)
                .items(links) { submit(links[it], true) }
                .positive(activity.getString(R.string.ui_open_all)) { batch(links); true }
                .negative())
        }
    }

    fun dispose() = messages.close()
}
