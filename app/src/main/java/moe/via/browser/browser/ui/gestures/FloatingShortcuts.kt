package moe.via.browser.browser.ui.gestures

import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import moe.via.browser.storage.preferences.NativeAction
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/** The fan faces into the page from the current snap position. Its center is the original touch target. */
internal class FloatingShortcuts(
    private val parent: ViewGroup,
    private val anchor: View,
    private val actions: List<NativeAction>
) {
    private val layer = FrameLayout(parent.context)
    private val size = anchor.dp(46)
    private val centerX = anchor.left + anchor.width / 2
    private val centerY = anchor.top + anchor.height / 2
    private var selected = -1
    private val atEdge = centerX < anchor.dp(96) || centerX + anchor.dp(96) > parent.width
    private val radius = anchor.dp(if (atEdge && centerY + anchor.dp(96) > parent.height) 126 else 96)
        .coerceAtMost(minOf(parent.width, parent.height) / 2 - size / 2)
    private val directions = run {
        val atBottom = centerY + radius > parent.height
        val left = centerX < radius
        val right = centerX + radius > parent.width
        val start = when {
            atBottom && left -> -PI / 2
            atBottom -> -PI
            left -> -PI / 2
            else -> -3 * PI / 2
        }
        val sweep = if (atBottom && (left || right)) PI / 2 else PI
        actions.indices.map {
            val angle = start + sweep * it / actions.lastIndex
            cos(angle).toFloat() to sin(angle).toFloat()
        }
    }

    init {
        actions.forEachIndexed { index, action ->
            val (x, y) = directions[index]
            val icon = ImageView(parent.context).apply {
                setImageResource(action.iconRes)
                contentDescription = context.getString(action.labelRes)
                val padding = dp(12)
                setPadding(padding, padding, padding, padding)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                elevation = dp(3).toFloat()
            }
            layer.addView(icon, FrameLayout.LayoutParams(size, size).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
                leftMargin = (centerX + radius * x).roundToInt() - size / 2
                topMargin = (centerY + radius * y).roundToInt() - size / 2
            })
            highlight(index, false)
        }
        layer.measure(View.MeasureSpec.makeMeasureSpec(parent.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(parent.height, View.MeasureSpec.EXACTLY))
        layer.layout(0, 0, parent.width, parent.height)
        parent.overlay.add(layer)
    }

    private fun highlight(index: Int, active: Boolean) {
        val icon = layer.getChildAt(index) as ImageView
        val colors = parent.context.palette
        (icon.background as GradientDrawable).setColor(if (active) colors.accent else colors.canvas)
        icon.setColorFilter(if (active) android.graphics.Color.WHITE else colors.icon)
    }

    fun select(dx: Float, dy: Float) {
        var nearest = -1
        var best = anchor.dp(30).toFloat()
        directions.forEachIndexed { index, (x, y) ->
            val distance = dx * x + dy * y
            if (distance > best) { best = distance; nearest = index }
        }
        if (selected == nearest) return
        if (selected >= 0) highlight(selected, false)
        selected = nearest
        if (selected >= 0) {
            highlight(selected, true)
            anchor.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun dismiss(): NativeAction? {
        parent.overlay.remove(layer)
        return actions.getOrNull(selected)
    }
}
