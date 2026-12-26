package moe.via.browser.feature.translation.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import moe.via.browser.R
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.palette

internal class PageTranslationButton(context: Context, configure: () -> Unit) : ImageView(context) {
    init {
        contentDescription = context.getString(R.string.ui_page_translation_title)
        setImageResource(R.drawable.ref_ic_menu_translate)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(context.palette.accent)
        }
        setPadding(dp(8), dp(8), dp(8), dp(8))
        elevation = dp(2).toFloat()
        alpha = .85f
        isFocusable = true
        setOnClickListener { configure() }
        layoutParams = FrameLayout.LayoutParams(dp(36), dp(36), Gravity.END or Gravity.BOTTOM).apply {
            marginEnd = dp(8)
            bottomMargin = dp(112)
        }
    }
}
