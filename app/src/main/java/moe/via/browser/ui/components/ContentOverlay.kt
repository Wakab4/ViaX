package moe.via.browser.ui.components

import moe.via.browser.R

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.widget.FrameLayout
import moe.via.browser.ui.theme.palette

/** Popovers cover the page; system and browser toolbars keep their own appearance. */
class ContentOverlay(private val activity: Activity, private val parent: FrameLayout, private val closed: () -> Unit = {}) {
    private var layer: FrameLayout? = null
    private var entrance: AnimatorSet? = null
    val isShowing get() = layer != null

    fun show(
        body: View, width: Int, top: Boolean, end: Boolean = false,
        fullHeight: Boolean = false, moveBackdrop: Boolean = true,
    ) {
        close()
        val backdrop = ColorDrawable(Color.BLACK).apply { alpha = if (moveBackdrop) 0x38 else 0 }
        val overlay = FrameLayout(activity).apply {
            background = backdrop
            contentDescription = activity.getString(R.string.ref_download_panel_hide)
            setOnClickListener { close() }
        }
        body.background = GradientDrawable().apply {
            setColor(if (fullHeight) activity.palette.canvas else if (activity.palette.night) 0xCC000000.toInt() else 0xEBFFFFFF.toInt())
            val radius = if (fullHeight) 0f else activity.dp(18).toFloat()
            cornerRadii = if (top) floatArrayOf(0f,0f,0f,0f,radius,radius,radius,radius)
                else floatArrayOf(radius,radius,radius,radius,0f,0f,0f,0f)
        }
        body.isClickable = true
        body.clipToOutline = true
        overlay.addView(body, FrameLayout.LayoutParams(width, if (fullHeight) -1 else -2,
            (if (top) Gravity.TOP else Gravity.BOTTOM) or if (end) Gravity.END else Gravity.START))
        val target = if (moveBackdrop) overlay else body
        val offset = if (top) -120f else 120f
        target.alpha = 0f
        target.translationY = offset
        parent.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        layer = overlay

        val slide = ObjectAnimator.ofPropertyValuesHolder(
            target,
            PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f),
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, offset, 0f),
        ).apply { interpolator = AccelerateInterpolator() }
        entrance = AnimatorSet().apply {
            val animation = play(slide)
            if (!moveBackdrop) {
                animation.with(ValueAnimator.ofInt(0, 0x38).apply {
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { backdrop.alpha = it.animatedValue as Int }
                })
            }
            duration = 160L
        }
        entrance?.start()
    }

    fun close(): Boolean {
        val existing = layer ?: return false
        entrance?.cancel()
        entrance = null
        parent.removeView(existing); layer = null
        closed()
        return true
    }
}
