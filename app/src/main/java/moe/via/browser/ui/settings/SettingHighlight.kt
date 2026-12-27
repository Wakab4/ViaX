package moe.via.browser.ui.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.palette

/** Draw a short search highlight without changing the row's ripple or selected state. */
internal fun RecyclerView.revealSetting(position: Int) {
    if (position < 0) return
    val manager = layoutManager as? LinearLayoutManager ?: return
    if (manager.orientation == RecyclerView.HORIZONTAL) {
        doOnPreDraw {
            manager.scrollToPositionWithOffset(position, width * 2 / 5)
            doOnPreDraw { highlightSetting(position) }
        }
    } else {
        manager.scrollToPositionWithOffset(position, dp(12))
        doOnPreDraw { highlightSetting(position) }
    }
}

private fun RecyclerView.highlightSetting(position: Int) {
    val row = layoutManager?.findViewByPosition(position) ?: return
    val tint = GradientDrawable().apply {
        setColor(context.palette.accent)
        cornerRadius = dp(6).toFloat()
        setBounds(0, 0, row.width, row.height)
        alpha = 0
    }
    row.overlay.add(tint)
    ValueAnimator.ofInt(0, 55, 55, 0).apply {
        startDelay = 180
        duration = 1200
        addUpdateListener {
            if (getChildAdapterPosition(row) != position) it.cancel()
            else tint.alpha = it.animatedValue as Int
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) { row.overlay.remove(tint) }
        })
        start()
    }
}
