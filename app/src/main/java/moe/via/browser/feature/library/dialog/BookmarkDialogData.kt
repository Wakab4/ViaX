package moe.via.browser.feature.library.dialog

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import android.content.Context
import android.os.Handler
import android.os.Looper
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.library.BookmarkSort
import moe.via.browser.feature.library.LibraryEntry
import moe.via.browser.feature.library.LibraryKind
import moe.via.browser.feature.library.data.LibraryRepository
import moe.via.browser.feature.library.data.BookmarkOrdering

internal data class BookmarkDialogRow(val entry: LibraryEntry, val parent: Boolean = false)
internal data class BookmarkDialogFolder(val id: String, val title: String, val rows: List<BookmarkDialogRow>)

/** Owns its connection independently from the Activity's shared repositories. All queries remain on one worker. */
internal class BookmarkDialogData(context: Context, private val injected: LibraryRepository?) : AutoCloseable {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var repository: LibraryRepository? = injected
    private var generation = 0L
    private var closed = false
    fun load(folderId: String, showHidden: Boolean = false, completed: (Result<BookmarkDialogFolder>) -> Unit) {
        if (closed) return
        val request = ++generation
        BrowserExecutors.persistence.execute {
            val result = runCatching {
                val store = repository ?: LibraryRepository(app).also { repository = it }
                val folders = store.folders(showHidden)
                val folder = folders.firstOrNull { it.id == folderId } ?: folders.firstOrNull { it.id.isEmpty() }
                val id = folder?.id.orEmpty()
                val values = app.getSharedPreferences("browser", Context.MODE_PRIVATE)
                val order = BookmarkOrdering.preferredOrder(values)
                val rows = store.bookmarks(id, sort = BookmarkSort.entries[order], showHidden = showHidden).map { BookmarkDialogRow(it) }.toMutableList()
                if (id.isNotEmpty()) {
                    val parentId = folder?.parentId.orEmpty()
                    val parent = folders.firstOrNull { it.id == parentId } ?: LibraryEntry("", LibraryKind.FOLDER, AppStrings.getString(R.string.ref_menu_bookmarks))
                    rows.add(0, BookmarkDialogRow(parent.copy(title = ".."), parent = true))
                }
                BookmarkDialogFolder(id, if (id.isEmpty()) AppStrings.getString(R.string.ref_menu_bookmarks) else folder?.title?.takeIf(String::isNotEmpty) ?: AppStrings.getString(R.string.ref_tab_switcher_untitled), rows)
            }
            main.post { if (!closed && request == generation) completed(result) }
        }
    }
    fun cancel() { generation++ }
    override fun close() {
        if (closed) return
        closed = true; generation++
        BrowserExecutors.persistence.execute { if (injected == null) repository?.close(); repository = null }
    }
}
