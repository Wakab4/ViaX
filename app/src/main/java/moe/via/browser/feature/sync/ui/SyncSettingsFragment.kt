package moe.via.browser.feature.sync.ui

import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import moe.via.browser.R
import moe.via.browser.feature.settings.SettingRow
import moe.via.browser.feature.settings.pages.SettingsRecordPage
import moe.via.browser.feature.sync.data.SyncRepository
import moe.via.browser.feature.sync.model.SyncData
import moe.via.browser.feature.sync.model.SyncMode
import moe.via.browser.feature.sync.sync.SyncManager
import moe.via.browser.ui.components.NativeToolbarTap
import moe.via.browser.ui.components.PageScaffold
import moe.via.browser.ui.components.recycler.NativeRecyclerEdgeEffect
import moe.via.browser.ui.components.recycler.NativeRecyclerView
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.message.BrowserMessages
import moe.via.browser.ui.tasks.NativeViewJobs

class SyncSettingsFragment : SettingsRecordPage() {
    private val repository by lazy { SyncRepository(requireContext().applicationContext) }
    private var manager: SyncManager? = null
    private var list: NativeRecyclerView? = null
    private var adapter: WebDavRows? = null
    private lateinit var dialogs: DialogScope
    private lateinit var jobs: NativeViewJobs
    private var lastManual = 0L

    override fun createPage(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val activity = requireActivity()
        val page = PageScaffold(activity, getString(R.string.ref_sync_page_title), ::closePage, appliesWindowInsets)
        dialogs = DialogScope()
        jobs = NativeViewJobs()
        val rows = WebDavRows(activity)
        val content = NativeRecyclerView(activity).apply {
            id = R.id.settings_page_list
            layoutManager = LinearLayoutManager(activity)
            clipToPadding = false
            NativeRecyclerEdgeEffect.install(this)
            adapter = rows
        }
        list = content
        adapter = rows
        page.showContent(content, bottomInsets = content)
        NativeToolbarTap.bind(page.toolbar) { content.smoothScrollToPosition(0) }
        render()
        return page.root
    }

    override fun onDestroyView() {
        manager?.close()
        manager = null
        jobs.close()
        dialogs.dispose()
        list?.dispose()
        list?.adapter = null
        list = null
        adapter = null
        super.onDestroyView()
    }

    private fun render() {
        val profile = repository.webDav()?.takeIf { it.configured }
        val configured = profile != null
        val title = if (profile == null) getString(R.string.ref_sync_page_webdav) else {
            val user = profile.username
            getString(R.string.ref_sync_page_webdav_user, if (user.length > 3) user.take(3) + "*".repeat(user.length - 3) else user)
        }
        val detail = when {
            profile == null -> getString(R.string.ref_sync_page_no_configuration)
            profile.lastSuccessAt == 0L -> getString(R.string.ref_sync_page_never)
            else -> getString(R.string.ref_sync_page_synced_time, relative(profile.lastSuccessAt))
        }
        val flags = profile?.flags ?: 0
        val data = DATA_ORDER.filter { flags and it.bit != 0 }.joinToString(getString(R.string.ref_sync_page_separator), transform = ::dataName)
        adapter?.submit(WebDavRows.Account(title, detail, configured, ::configuration, { sync(SyncMode.MERGE) }, ::manual),
            getString(R.string.ref_sync_page_automatic),
            SettingRow.Toggle(getString(R.string.ref_sync_page_automatic), profile?.autoSync == true, enabled = configured) { enabled ->
                repository.setWebDavFlags(if (enabled) flags or 1 else flags and 1.inv()); render()
            },
            SettingRow.Link(getString(R.string.ref_sync_page_data), data.ifEmpty { getString(R.string.ref_sync_page_none) }, configured) { chooseData(SyncMode.MERGE) },
            SettingRow.Link(getString(R.string.ref_sync_page_manual), enabled = configured, onClick = ::manual))
    }
    private fun relative(timestamp: Long): CharSequence {
        val now = System.currentTimeMillis()
        return if (now - timestamp < 60000L) getString(R.string.ref_script_page_just_now)
            else DateUtils.getRelativeTimeSpanString(timestamp, now, 60000, 65552)
    }

    private fun configuration() {
        dialogs.show(WebDavConfigurationDialog(requireActivity(), repository.webDav(), { fields ->
            updateProfile {
                repository.saveWebDav(fields.address, fields.username, fields.password.takeIf(String::isNotEmpty),
                    fields.digest, fields.path, fields.trustSelfSigned)
            }
        }, { fields ->
            updateProfile {
                repository.removeWebDav(fields.address, fields.username, fields.digest, fields.path, fields.trustSelfSigned)
            }
        }))
    }

    private fun updateProfile(change: () -> Unit) {
        jobs.launch(change, failed = { BrowserMessages.show(requireActivity(), R.string.ui_sync_credential_save_error) }) { render() }
    }

    private fun chooseData(after: SyncMode) {
        val profile = repository.webDav() ?: return
        val selected = DATA_ORDER.indices.filterTo(linkedSetOf()) { profile.flags and DATA_ORDER[it].bit != 0 }
        dialogs.show(BrowserDialog(requireActivity(), getString(R.string.ref_sync_page_data)).multipleChoice(DATA_ORDER.map(::dataName), selected)
            .negative(getString(android.R.string.cancel)).positive(getString(android.R.string.ok)) { dialog ->
                val mask = dialog.selectedIndices.fold(0) { value, index -> value or DATA_ORDER[index].bit }
                repository.setWebDavFlags(profile.flags and 112.inv() or mask); render()
                if (mask > 0) sync(after)
                true
            })
    }

    private fun manual() {
        dialogs.show(BrowserDialog(requireActivity(), getString(R.string.ref_sync_page_manual)).iconItems(
            listOf(getString(R.string.ref_sync_page_push), getString(R.string.ref_sync_page_pull)),
            listOf(R.drawable.ref_skin_upload, R.drawable.ref_action_download), setOf(0, 1)
        ) { index ->
            val warning = if (index == 0) R.string.ref_sync_page_push_confirm else R.string.ref_sync_page_pull_confirm
            dialogs.show(BrowserDialog(requireActivity(), getString(R.string.ref_sync_page_warning), getString(warning))
                .negative().positive(getString(android.R.string.ok)) {
                    sync(if (index == 0) SyncMode.PUSH_LOCAL else SyncMode.PULL_REMOTE)
                    true
                })
        })
    }

    private fun sync(mode: SyncMode) {
        val address = repository.webDav()?.baseUrl ?: return
        val browser = activity as? moe.via.browser.BrowserActivity
        if (browser != null) browser.withLocalNetwork(address) {
            if (isAdded && view != null) syncAuthorized(mode)
        } else syncAuthorized(mode)
    }
    private fun syncAuthorized(mode: SyncMode) {
        val profile = repository.webDav() ?: return
        if (profile.data.isEmpty()) { chooseData(mode); return }
        val now = SystemClock.elapsedRealtime()
        if (now - lastManual < 1000) return
        lastManual = now
        val owner = manager ?: SyncManager(requireContext().applicationContext).also { manager = it }
        owner.sync(mode = mode) { report ->
            if (!report.cancelled) {
                if (report.success) {
                    BrowserMessages.show(requireActivity(), R.string.ref_sync_page_complete)
                    render()
                } else {
                    val errors = report.error?.let(::listOf) ?: report.errors.mapNotNull { it.error }.distinct()
                    dialogs.show(BrowserDialog(requireActivity(), getString(R.string.ref_sync_page_failed), errors.joinToString("\n"))
                        .positive(getString(android.R.string.ok)))
                }
            }
        }
    }

    private fun dataName(value: SyncData) = getString(when (value) {
        SyncData.FAVORITES -> R.string.ref_sync_page_favorites; SyncData.BOOKMARKS -> R.string.ref_sync_page_bookmarks; SyncData.SETTINGS -> R.string.ref_sync_page_settings
    })

    companion object {
        private val DATA_ORDER = listOf(SyncData.FAVORITES, SyncData.BOOKMARKS, SyncData.SETTINGS)
    }
}
