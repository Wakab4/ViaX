package moe.via.browser.feature.report

import moe.via.browser.R

import android.app.Activity
import moe.via.browser.ui.components.BrowserMessage
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope

/** The report form has its own lifecycle and submits only after the user presses its positive action. */
class ReportController(
    private val activity: Activity,
    private val currentTitle: () -> String?
) {
    private val dialogs = DialogScope()
    private val messages = BrowserMessage(activity)
    private var disposed = false

    fun show(url: String?): Boolean {
        if (disposed || !supports(url)) return false
        val pageUrl = url ?: return false
        val dialog = BrowserDialog(activity, activity.getString(R.string.ref_menu_report))
            .singleChoice(REASONS.map { activity.getString(it) }, -1)
        val note = dialog.field("", activity.getString(R.string.ui_report_note), 1)
        dialog.positive(activity.getString(android.R.string.ok)) { form ->
            val value = note.text.toString()
            val reason = reasonCode(form.selectedIndices)
            if (value.isNotEmpty() || reason != 0) {
                ReportClient.submit(ReportPayload(pageUrl, reason, currentTitle(), value))
                // Native acknowledges dispatch immediately; there is no response-dependent form state.
                messages.show(activity.getString(R.string.ui_report_success))
            }
            true
        }.negative()
        dialogs.show(dialog)
        return true
    }

    fun updateGeometry() = dialogs.updateGeometry()

    fun dispose() {
        if (disposed) return
        disposed = true
        dialogs.dispose()
        messages.close()
    }

    companion object {
        private val REASONS = listOf(R.string.ui_report_ads, R.string.ui_report_danger, R.string.ui_report_layout)

        fun supports(url: String?): Boolean = url != null &&
            (url.length > 6 && url.startsWith("http://", true) ||
                url.length > 7 && url.startsWith("https://", true))

        private fun reasonCode(selected: Set<Int>): Int = selected.sumOf { index ->
            // T3 deliberately skips index zero despite the native {1, 2, 4} lookup table.
            if (index in 1..2) intArrayOf(1, 2, 4)[index] else 0
        }
    }
}
