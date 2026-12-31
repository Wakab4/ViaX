package moe.via.browser.feature.library.history.document

import android.content.Context
import moe.via.browser.R
import moe.via.browser.core.logging.NativeLog as Log
import moe.via.browser.feature.library.history.HistoryDirtyState
import moe.via.browser.feature.library.history.data.HistoryRecord
import moe.via.browser.feature.library.history.data.HistoryRepository
import moe.via.browser.feature.internalpages.GeneratedPageFiles
import moe.via.browser.feature.internalpages.render.GeneratedListCss
import moe.via.browser.feature.internalpages.render.GeneratedPageMarkup
import moe.via.browser.feature.internalpages.render.GeneratedPageStyle
import moe.via.browser.feature.privacy.PrivacyLock
import java.io.BufferedWriter
import java.io.FileWriter

/** u9.c.g: synchronous worker generation; the WebView receives the actual owned file URL. */
class HistoryDocument(context: Context) {
    private val app = context.applicationContext

    fun generate(options: HistoryDocumentOptions): String {
        val file = GeneratedPageFiles.file(app, NAME)
        if (HistoryDirtyState.isDirty() || !file.exists()) {
            try {
                FileWriter(file).use { output ->
                    BufferedWriter(output).use { writer ->
                        writer.write(GeneratedPageMarkup.head(options.title))
                        writer.write("<style>${GeneratedListCss.render(GeneratedPageStyle(options.isRtl, options.isNight, options.isLight))}</style>")
                        writer.write("<body><div class='frosted-glass' id='gesture-indicator'></div><div id=\"content\">")
                        if (PrivacyLock.isHistoryLocked(app)) {
                            writer.write(GeneratedPageMarkup.hint(app.getString(R.string.privacy_history_locked)))
                        } else {
                            val records = recent()
                            if (records.isEmpty()) writer.write(GeneratedPageMarkup.hint(options.empty))
                            else if (options.globalIncognito) writer.write(GeneratedPageMarkup.hint(options.incognitoHint))
                            for (record in records) writer.write(GeneratedPageMarkup.row(record.url.orEmpty(), record.title.orEmpty(), "clock"))
                        }
                        writer.write("</div></body></html>")
                        // Native clears before BufferedWriter.close/flush, including that failure boundary.
                        HistoryDirtyState.clear()
                    }
                }
            } catch (_: Exception) { }
        }
        return "file://${file.path}"
    }

    private fun recent(): List<HistoryRecord> = try {
        HistoryRepository(app).use { it.recent(limit = 256) }
    } catch (error: Exception) {
        Log.warn("History", "History document query", error)
        emptyList()
    }

    companion object {
        private const val NAME = "history.html"
        fun url(context: Context): String = GeneratedPageFiles.url(context, NAME)

        /** Match the one raw owned path, with only the Native query/fragment suffix allowance. */
        fun isPage(context: Context, url: String?): Boolean = GeneratedPageFiles.isPage(context, url, NAME)
    }
}
