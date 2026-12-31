package moe.via.browser.feature.privacy

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import moe.via.browser.R
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.components.surface
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette

/** Centered placeholder shown in place of locked browsing history or recently closed tabs. */
internal class PrivacyLockedView(
    context: Context,
    titleRes: Int,
    onUnlock: () -> Unit,
) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(24), dp(24), dp(24))

        addView(ImageView(context).apply {
            setImageResource(R.drawable.ref_ic_lock)
            imageTintList = ColorStateList.valueOf(context.palette.secondary)
        }, LayoutParams(dp(28), dp(28)))

        addView(NativeTypography.text(context).apply {
            setText(titleRes)
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(context.palette.text)
        }, LayoutParams(-2, -2).apply { topMargin = dp(12) })

        addView(NativeTypography.text(context).apply {
            setText(R.string.privacy_lock_unlock)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(context.palette.accent)
            minimumHeight = dp(38)
            setPadding(dp(24), 0, dp(24), 0)
            background = context.surface(context.palette.input, 19)
            setOnClickListener { onUnlock() }
        }, LayoutParams(-2, dp(38)).apply { topMargin = dp(14) })
    }
}
