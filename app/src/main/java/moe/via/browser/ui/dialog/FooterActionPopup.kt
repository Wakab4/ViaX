package moe.via.browser.ui.dialog

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.TextView
import moe.via.browser.R
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette

/** Compact destructive confirmations share the footer action's position and surface. */
internal object FooterActionPopup {
    fun anchor(activity: Activity, button: View, dialog: BrowserDialog): BrowserDialog {
        val position = IntArray(2)
        button.getLocationOnScreen(position)
        return dialog.widthDp(264).anchoredAt(position[0], position[1] + button.height / 2 + activity.dp(12))
    }

    fun confirmation(activity: Activity, button: View, message: CharSequence, action: CharSequence,
        title: CharSequence? = null, confirmed: () -> Unit): BrowserDialog {
        val body = NativeTypography.text(activity).apply {
            text = message; textSize = 12f; setTextColor(activity.palette.secondary)
            minHeight = activity.dp(40); gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
        }
        val dialog = BrowserDialog(activity, title).custom(body).neutral(action) {
            confirmed(); true
        }.apply {
            findViewById<TextView>(R.id.dialog_title)?.textSize = 14f
            findViewById<TextView>(R.id.dialog_neutral)?.setTextColor(0xFFD64146.toInt())
        }
        if (button.parent is moe.via.browser.ui.components.toolbar.NativePageToolbar) return dialog.anchoredTo(button)
        return anchor(activity, button, dialog)
    }
}
