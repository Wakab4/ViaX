package moe.via.browser.feature.library.navigation

import android.app.Activity
import android.view.View
import moe.via.browser.R
import moe.via.browser.feature.library.LibraryEntry
import moe.via.browser.feature.library.LibraryKind
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.dialog.FooterActionPopup

/** Row menus and footer selection confirmations retain separate action scopes. */
internal class LibraryContextMenuController(private val activity: Activity, private val host: Host) : AutoCloseable {
    interface Host {
        fun open(entry: LibraryEntry, where: LibraryOpenWhere)
        fun edit(entry: LibraryEntry)
        fun favorite(entry: LibraryEntry)
        fun delete(entries: List<LibraryEntry>)
        fun copy(entry: LibraryEntry)
        fun share(entry: LibraryEntry)
        fun toggleFolderHidden(entry: LibraryEntry)
    }
    private enum class Action(val label: Int, val icon: Int) {
        BACKGROUND(R.string.ref_library_dialog_background, R.drawable.ref_action_background),
        FOREGROUND(R.string.ref_library_dialog_foreground, R.drawable.ref_action_new_tab),
        EDIT(R.string.ref_library_dialog_edit, R.drawable.ref_skin_edit),
        FAVORITE(R.string.ref_library_dialog_favorite, R.drawable.ref_skin_add_to_homepage),
        DELETE(R.string.ref_library_dialog_delete, R.drawable.ref_ic_menu_delete),
        COPY(R.string.ref_library_dialog_copy, R.drawable.ref_action_link),
        SHARE(R.string.ref_library_dialog_share, R.drawable.ref_ic_menu_share),
        TOGGLE_HIDDEN(R.string.bookmark_folder_hide, R.drawable.ref_skin_eye_off)
    }
    private val scope = DialogScope()
    private var closed = false

    fun show(anchor: View, entry: LibraryEntry) {
        if (closed || activity.isFinishing || activity.isDestroyed) return
        val actions = when (entry.kind) {
            LibraryKind.FOLDER -> listOf(Action.BACKGROUND, Action.FOREGROUND, Action.EDIT, Action.FAVORITE, Action.TOGGLE_HIDDEN, Action.DELETE)
            LibraryKind.BOOKMARK -> listOf(Action.BACKGROUND, Action.FOREGROUND, Action.EDIT, Action.FAVORITE, Action.DELETE, Action.COPY, Action.SHARE)
            // Keep the existing offline actions; PDF/export and its file-sharing protocol are separate missing work.
            else -> listOf(Action.FOREGROUND, Action.SHARE, Action.DELETE)
        }
        val labels = actions.map { action ->
            activity.getString(if (action == Action.TOGGLE_HIDDEN && entry.hidden) R.string.bookmark_folder_unhide else action.label)
        }
        val icons = actions.map { action ->
            if (action == Action.TOGGLE_HIDDEN && entry.hidden) R.drawable.ref_action_view_image else action.icon
        }
        val destructive = actions.indexOf(Action.DELETE).takeIf { it >= 0 }?.let(::setOf).orEmpty()
        scope.show(BrowserDialog(activity).iconItems(labels, icons, destructive) { index ->
            if (closed) return@iconItems
            when (actions[index]) {
                Action.BACKGROUND -> host.open(entry, LibraryOpenWhere.BACKGROUND)
                Action.FOREGROUND -> host.open(entry, LibraryOpenWhere.FOREGROUND)
                Action.EDIT -> host.edit(entry)
                Action.FAVORITE -> host.favorite(entry)
                Action.DELETE -> deleteOne(entry)
                Action.COPY -> host.copy(entry)
                Action.SHARE -> host.share(entry)
                Action.TOGGLE_HIDDEN -> host.toggleFolderHidden(entry)
            }
        }.anchoredTo(anchor))
    }

    private fun deleteOne(entry: LibraryEntry) {
        val title = activity.getString(if (entry.isFolder) R.string.ref_library_dialog_delete_folder_title else R.string.ref_library_dialog_delete)
        val message = activity.getString(if (entry.isFolder) R.string.ref_library_dialog_delete_folder_message else R.string.ref_library_dialog_delete_item_message, entry.title)
        confirm(title, message) { host.delete(listOf(entry)) }
    }

    fun deleteSelected(anchor: View, values: () -> List<LibraryEntry>) {
        if (closed) return
        val snapshot = values()
        if (snapshot.isEmpty()) return
        val offline = snapshot.all { it.kind == LibraryKind.OFFLINE }
        val message = activity.resources.getQuantityString(R.plurals.ref_library_delete_count_prompt, snapshot.size, snapshot.size)
        var submitted = false
        scope.show(FooterActionPopup.confirmation(activity, anchor, message, activity.getString(R.string.ref_library_context_delete)) {
            if (closed || submitted) return@confirmation
            submitted = true
            // The bookmark footer reads selection at confirmation; Native offline confirmation captures its positions.
            val current = if (offline) snapshot else values()
            if (current.isNotEmpty()) host.delete(current)
        })
    }

    private fun confirm(title: String, message: String, confirmed: () -> Unit) {
        var submitted = false
        scope.show(BrowserDialog(activity, title, message).positive(activity.getString(android.R.string.ok)) {
            if (!closed && !submitted) { submitted = true; confirmed() }
            true
        }.negative(activity.getString(android.R.string.cancel)))
    }
    override fun close() { if (!closed) { closed = true; scope.dispose() } }
}
