package moe.via.browser.feature.library.ui

import android.app.Activity
import android.view.View
import moe.via.browser.R
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope

/** cb.e0.a4/b4: both lists use the left footer action's original raw anchor offset. */
internal class BookmarkMoreMenuController(private val activity: Activity, private val host: Host) : AutoCloseable {
    data class State(val root: Boolean, val details: Boolean, val order: Int, val hasHidden: Boolean, val showHidden: Boolean)
    interface Host {
        fun state(): State
        fun addBookmark()
        fun addFolder()
        fun setOrder(order: Int)
        fun setDetails(details: Boolean)
        fun toggleHiddenFolders()
        fun importBookmarks()
        fun exportBookmarks()
    }
    private enum class Action(val label: Int, val icon: Int) {
        ADD(R.string.ref_bookmark_more_add, R.drawable.ref_action_add),
        FOLDER(R.string.ref_bookmark_more_folder, R.drawable.ref_skin_folder_add),
        SORT(R.string.ref_bookmark_more_sort, R.drawable.ref_skin_reorder),
        HIDE_DETAILS(R.string.ref_bookmark_more_hide_details, R.drawable.ref_skin_collapse_text),
        SHOW_DETAILS(R.string.ref_bookmark_more_show_details, R.drawable.ref_skin_expand_text),
        IMPORT(R.string.ref_bookmark_more_import, R.drawable.ref_skin_import),
        EXPORT(R.string.ref_bookmark_more_export, R.drawable.ref_skin_export),
        SHOW_HIDDEN(R.string.bookmark_folders_show_hidden, R.drawable.ref_action_view_image),
        HIDE_HIDDEN(R.string.bookmark_folders_stop_showing_hidden, R.drawable.ref_skin_eye_off)
    }
    private val scope = DialogScope()
    private var closed = false

    fun show(anchor: View) {
        if (closed || activity.isFinishing || activity.isDestroyed) return
        val state = host.state()
        val actions = buildList {
            add(Action.ADD); add(Action.FOLDER); add(Action.SORT)
            add(if (state.details) Action.HIDE_DETAILS else Action.SHOW_DETAILS)
            if (state.showHidden) add(Action.HIDE_HIDDEN)
            else if (state.hasHidden) add(Action.SHOW_HIDDEN)
            if (state.root) { add(Action.IMPORT); add(Action.EXPORT) }
        }
        scope.show(position(BrowserDialog(activity).iconItems(actions.map { activity.getString(it.label) }, actions.map { it.icon }) { index ->
            if (closed) return@iconItems
            when (actions[index]) {
                Action.ADD -> host.addBookmark()
                Action.FOLDER -> host.addFolder()
                Action.SORT -> sort(anchor)
                Action.HIDE_DETAILS -> host.setDetails(false)
                Action.SHOW_DETAILS -> host.setDetails(true)
                Action.IMPORT -> host.importBookmarks()
                Action.EXPORT -> host.exportBookmarks()
                Action.SHOW_HIDDEN, Action.HIDE_HIDDEN -> host.toggleHiddenFolders()
            }
        }, anchor))
    }

    private fun sort(anchor: View) {
        val labels = listOf(R.string.ref_bookmark_more_sort_oldest, R.string.ref_bookmark_more_sort_newest,
            R.string.ref_bookmark_more_sort_name).map(activity::getString)
        scope.show(position(BrowserDialog(activity).singleChoice(labels, host.state().order) { order ->
            if (!closed) host.setOrder(order)
        }, anchor))
    }

    private fun position(dialog: BrowserDialog, anchor: View): BrowserDialog {
        val point = IntArray(2)
        anchor.getLocationOnScreen(point)
        return dialog.anchoredAt(point[0] - anchor.width, point[1])
    }

    override fun close() { if (!closed) { closed = true; scope.dispose() } }
}
