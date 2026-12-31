package moe.via.browser.feature.library.pages

import android.os.Bundle
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import moe.via.browser.R
import moe.via.browser.feature.internalpages.GeneratedPageDirtyState
import moe.via.browser.feature.library.ui.BookmarkDialogs
import moe.via.browser.feature.library.BookmarkSort
import moe.via.browser.feature.library.LibraryEntry as Entry
import moe.via.browser.feature.library.LibraryKind
import moe.via.browser.feature.library.ui.LibraryRow
import moe.via.browser.feature.library.LibraryTab
import moe.via.browser.feature.library.data.BookmarkDisplayMode
import moe.via.browser.feature.library.data.BookmarkOrdering
import moe.via.browser.feature.library.ui.BookmarkMoreMenuController
import moe.via.browser.feature.library.ui.recycler.LibraryDragController
import moe.via.browser.feature.library.ui.recycler.LibraryProcessState
import moe.via.browser.feature.privacy.PrivacyAuthentication
import moe.via.browser.ui.message.BrowserMessages

class BookmarksPageFragment : LibraryItemsPageFragment() {
    override val tab = LibraryTab.BOOKMARKS
    private val preferences by lazy { requireContext().getSharedPreferences("browser", android.content.Context.MODE_PRIVATE) }
    private var folder = ""
    private var folderParent = ""
    override var showHiddenFolders = false
        private set
    private var loadVersion = 0L
    private var forms: BookmarkDialogs? = null
    private var more: BookmarkMoreMenuController? = null
    private var drag: LibraryDragController? = null
    private var auth: PrivacyAuthentication? = null
    private val documents = BookmarkPageDocuments(this, { repository }, ::reload)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState); folder = LibraryProcessState.read(tab)?.folder.orEmpty()
        auth = PrivacyAuthentication(requireActivity())
        forms = BookmarkDialogs(parent, repository, viewLifecycleOwner); documents.bind()
        adapter.details = BookmarkDisplayMode.details(preferences)
        more = BookmarkMoreMenuController(requireActivity(), object : BookmarkMoreMenuController.Host {
            override fun state() = BookmarkMoreMenuController.State(folder.isEmpty(), adapter.details,
                BookmarkOrdering.preferredOrder(preferences))
            override fun addBookmark() { forms?.edit("", "", folder, showHidden = showHiddenFolders, onSaved = ::reload) }
            override fun addFolder() { forms?.folder(folder, showHidden = showHiddenFolders, onSaved = ::reload) }
            override fun setOrder(order: Int) {
                if (BookmarkOrdering.preferredOrder(preferences) == order) return
                BookmarkOrdering.setOrder(preferences, order); GeneratedPageDirtyState.markDirty(GeneratedPageDirtyState.BOOKMARKS); reload()
            }
            override fun setDetails(details: Boolean) { adapter.details = details; BookmarkDisplayMode.setDetails(preferences, details); update() }
            override fun importBookmarks() = documents.import()
            override fun exportBookmarks() {
                if (repository.hasHiddenFolders() && !showHiddenFolders) {
                    unlockFolders(getString(R.string.ref_bookmark_more_export)) { documents.export() }
                } else {
                    documents.export()
                }
            }
        })
        drag = LibraryDragController(page!!.list, adapter, object : LibraryDragController.Actions {
            override fun canStart() = query.isEmpty()
            override fun enabled() = query.isEmpty() && BookmarkOrdering.preferredOrder(preferences) != 2
            override fun persist(folder: Boolean) {
                val ordered = adapter.rows.mapNotNull { (it as? LibraryRow.Item)?.takeUnless(LibraryRow.Item::immutable)?.entry }
                entries = ordered
                val group = ordered.filter { it.isFolder == folder }.let { if (BookmarkOrdering.preferredOrder(preferences) == 1) it.reversed() else it }
                work({ repository.reorder(group) }) { }
            }
        })
        reload()
    }
    override fun reload() {
        val version = ++loadVersion
        val currentFolder = folder
        val currentQuery = query
        val showHidden = showHiddenFolders
        val sort = BookmarkSort.entries[BookmarkOrdering.preferredOrder(preferences)]
        work({
            val directory = repository.findFolder(currentFolder, showHidden)
            directory to repository.bookmarks(directory?.id.orEmpty(), currentQuery.trim(), sort, includeFolderCounts = true, showHidden = showHidden)
        }) { (directory, rows) ->
            if (version != loadVersion) return@work
            folder = directory?.id.orEmpty(); folderParent = directory?.parentId.orEmpty()
            adapter.draggingAllowed = currentQuery.isEmpty() && sort != BookmarkSort.NAME
            val up = directory?.takeIf { it.id.isNotEmpty() && currentQuery.isBlank() }?.let { Entry(it.parentId, LibraryKind.FOLDER, "..") }
            show(rows, up)
        }
    }
    private fun unlockFolders(title: String, onUnlocked: () -> Unit) {
        auth?.authenticate(
            title.ifBlank { getString(R.string.bookmark_folders_show_hidden) },
            getString(R.string.privacy_lock_verify_subtitle),
            onSuccess = {
                showHiddenFolders = true
                parent.updateLockAction()
                onUnlocked()
            },
        )
    }
    override fun guardEntry(entry: Entry, action: () -> Unit) {
        if (!showHiddenFolders && entry.isFolder && entry.hidden) unlockFolders(entry.title, action) else action()
    }
    override fun guardEntries(entries: List<Entry>, action: () -> Unit) {
        val locked = entries.firstOrNull { it.isFolder && it.hidden }
        if (!showHiddenFolders && locked != null) unlockFolders(locked.title, action) else action()
    }
    override fun openFolder(entry: Entry) = guardEntry(entry) {
        range.finish(); folder = entry.id; setQueryText(""); reload()
    }
    override fun editEntry(entry: Entry) {
        if (entry.isFolder) forms?.folder(entry.parentId, entry, showHidden = showHiddenFolders, onSaved = ::reload)
        else forms?.edit(entry.title, entry.url, entry.parentId, entry, showHidden = showHiddenFolders, onSaved = ::reload)
    }
    override fun toggleFolderHidden(entry: Entry) {
        if (!entry.hidden) {
            if (!PrivacyAuthentication.ensureDeviceSecure(requireActivity())) return
            work({ repository.setBookmarkFolderHidden(entry.id, true) }) {
                BrowserMessages.show(requireActivity(), R.string.bookmark_folder_locked_toast)
                reload()
            }
        } else {
            guardEntry(entry) {
                work({ repository.setBookmarkFolderHidden(entry.id, false) }) {
                    reload()
                    if (!repository.hasHiddenFolders() && showHiddenFolders) {
                        showHiddenFolders = false
                        parent.updateLockAction()
                    }
                }
            }
        }
    }
    override fun drag(holder: RecyclerView.ViewHolder) { drag?.start(holder) }
    override fun footerLeft() { if (editing) super.footerLeft() else page?.bookmarkMoreAnchor?.let { more?.show(it) } }
    override fun footerMove() {
        val selected = adapter.selectedEntries()
        guardEntries(selected) { forms?.move(selected, folder, showHidden = showHiddenFolders, onMoved = ::reload) }
    }
    override fun folderState() = if (showHiddenFolders) repository.unlockedAncestor(folder) else folder
    internal override fun canLockSession() = showHiddenFolders
    internal override fun lockSession() {
        if (!showHiddenFolders) return
        showHiddenFolders = false
        folder = repository.unlockedAncestor(folder)
        if (editing) { range.finish(); editing = false; adapter.clearSelection() }
        reload()
        parent.updateLockAction()
    }
    override fun onStop() {
        super.onStop()
        if (showHiddenFolders && auth?.isPrompting != true && !requireActivity().isChangingConfigurations) {
            lockSession()
        }
    }
    internal override fun canSwipeBack() = folder.isEmpty() && super.canSwipeBack()
    internal override fun back(): Boolean { if (super.back()) return true; if (folder.isEmpty()) return false; folder = folderParent; reload(); return true }
    override fun onDestroyView() {
        showHiddenFolders = false
        auth?.dispose(); auth = null
        drag?.close(); drag = null; more?.close(); more = null
        forms?.close(); forms = null; documents.close(); super.onDestroyView()
    }
}

