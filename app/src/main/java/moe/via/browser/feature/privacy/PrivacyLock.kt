package moe.via.browser.feature.privacy

import android.content.Context
import moe.via.browser.feature.internalpages.GeneratedPageFiles
import moe.via.browser.feature.library.history.HistoryDirtyState

internal object PrivacyLock {
    private const val PREFS = "privacy_lock"
    private const val HISTORY_LOCKED = "history_locked"

    fun isHistoryLocked(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(HISTORY_LOCKED, false)

    fun setHistoryLocked(context: Context, locked: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(HISTORY_LOCKED, locked)
            .apply()
        HistoryDirtyState.markDirty()
        if (locked) runCatching { GeneratedPageFiles.file(app, "history.html").delete() }
    }
}
