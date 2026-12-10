package moe.via.browser.feature.backup.model

import moe.via.browser.R
import androidx.annotation.StringRes

/** Native local-backup bits differ from WebDAV's three-data flags. */
enum class BackupData(val bit: Int, @param:StringRes val title: Int, val fileName: String) {
    BOOKMARKS(2, R.string.ref_menu_bookmarks, "bookmarks.html"), FAVORITES(4, R.string.ref_sync_page_favorites, "favorites.txt"),
    HISTORY(8, R.string.ref_menu_history, "history.txt"), CLOSED_TABS(16, R.string.ref_closed_tabs_title, "tabs.txt"),
    SETTINGS(1, R.string.ref_menu_settings, "settings.txt"), PASSWORDS(32, R.string.ref_password_csv_saved, "pass.enc");
    companion object { val DEFAULT = entries.filterTo(linkedSetOf()) { it != PASSWORDS } }
}

enum class ImportMode(val nativeValue: Int) { MERGE(0), REPLACE(1), RECONCILE(2) }
data class BackupItemResult(val data: BackupData, val count: Int = 0, val error: String? = null)
data class BackupResult(val items: List<BackupItemResult>) {
    val errors get() = items.filter { it.error != null }
    val successful get() = items.filter { it.error == null }
}
