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
import moe.via.browser.ui.blur.BackdropBlur
import moe.via.browser.ui.blur.BlurFrameLayout
import moe.via.browser.ui.theme.palette

/** Popovers cover the page; system and browser toolbars keep their own appearance. */
class ContentOverlay(private val activity: Activity, private val parent: FrameLayout, private val closed: () -> Unit = {}) {
    private var layer: FrameLayout? = null
    private var entrance: AnimatorSet? = null
    val isShowing get() = layer != null

    fun show(
        body: View, width: Int, top: Boolean, end: Boolean = false,
        fullHeight: Boolean = false, moveBackdrop: Boolean = true, backdropColor: Int = 0x1F000000,
    ) {
        close()
        val targetAlpha = Color.alpha(backdropColor)
        val backdrop = ColorDrawable(Color.rgb(Color.red(backdropColor), Color.green(backdropColor), Color.blue(backdropColor))).apply {
            alpha = if (moveBackdrop) targetAlpha else 0
        }
        val overlay = FrameLayout(activity).apply {
            background = backdrop
            contentDescription = activity.getString(R.string.ref_download_panel_hide)
            setOnClickListener { close() }
        }
        val card: View = if (fullHeight) {
            body.apply {
                background = GradientDrawable().apply { setColor(activity.palette.canvas) }
                isClickable = true
            }
        } else {
            val radius = activity.dp(18).toFloat()
            val fallback = if (activity.palette.night) 0xCC000000.toInt() else 0xEBFFFFFF.toInt()
            BlurFrameLayout(activity).apply {
                isClickable = true
                BackdropBlur.bindSurface(this, fallback, if (top) 0f else radius, if (top) radius else 0f)
                addView(body, FrameLayout.LayoutParams(-1, -2))
            }
        }
        overlay.addView(card, FrameLayout.LayoutParams(width, if (fullHeight) -1 else -2,
            (if (top) Gravity.TOP else Gravity.BOTTOM) or if (end) Gravity.END else Gravity.START))
        val target = if (moveBackdrop) overlay else card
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
            if (!moveBackdrop && targetAlpha > 0) {
                animation.with(ValueAnimator.ofInt(0, targetAlpha).apply {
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
