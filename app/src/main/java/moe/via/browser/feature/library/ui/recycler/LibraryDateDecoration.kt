package moe.via.browser.feature.library.ui.recycler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import moe.via.browser.R
import moe.via.browser.feature.library.LibraryEntry
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.palette
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** qt2: date sections are 32 dp decorations, so adapter positions remain record positions. */
internal class LibraryDateDecoration(private val context: Context, private val milliseconds: Boolean = false) :
    RecyclerView.ItemDecoration(), RecyclerView.OnItemTouchListener {
    private data class Section(val first: Int, val label: String)
    private var sections: List<Section> = emptyList()
    private var count = 0
    private val height = context.dp(32)
    private val margin = context.dp(14)
    private val horizontalPadding = context.dp(16)
    private val topInset = context.dp(4)
    private val slide = context.dp(12)
    private val touchBounds = RectF()
    private val textBounds = Rect()
    private val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = context.resources.displayMetrics.scaledDensity * 11f
        if (rtl) textAlign = Paint.Align.RIGHT
    }
    fun submit(entries: List<LibraryEntry>) {
        count = entries.size
        val calendar = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
        val currentYearLimit = -calendar.get(Calendar.DAY_OF_YEAR)
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        val unit = if (milliseconds) 1L else 1000L
        val step = 86400000L / unit
        var day = calendar.timeInMillis / unit
        var relative = 1
        val current = SimpleDateFormat(context.getString(R.string.ref_library_history_current_year), Locale.getDefault())
        val other = SimpleDateFormat(context.getString(R.string.ref_library_history_other_year), Locale.getDefault())
        sections = buildList {
            entries.forEachIndexed { index, entry ->
                val stamp = entry.updatedAt
                if (stamp < day) {
                    while (day > stamp) { day -= step; relative-- }
                    val label = when (relative) {
                        0 -> context.getString(R.string.ref_library_history_today)
                        -1 -> context.getString(R.string.ref_library_history_yesterday)
                        else -> (if (relative > currentYearLimit) current else other).format(Date(day * unit))
                    }
                    add(Section(index, label))
                }
            }
        }
    }
    private fun section(position: Int) = sections.indexOfLast { it.first <= position }
    override fun getItemOffsets(out: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        out.top = if (sections.any { it.first == position }) height else 0
    }
    override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        touchBounds.setEmpty()
        (parent.getChildAt(0) as? LibraryItemView)?.title?.typeface?.let { paint.typeface = it }
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            val position = parent.getChildAdapterPosition(child)
            val group = section(position)
            if (position !in 0 until count || group < 0) continue
            val next = sections.getOrNull(group + 1)?.first ?: count
            val translation = (child.translationY + .5f).toInt()
            if (index == 0) {
                val top = if (position == next - 1) minOf(child.bottom - height, parent.paddingTop) else parent.paddingTop
                val fraction = if (child.top >= 0) 1f - child.top.toFloat() / height else 1f
                drawHeader(canvas, sections[group].label, parent.paddingLeft, top, parent.width - parent.paddingRight, top + height, translation, fraction)
            } else if (position == sections[group].first) {
                drawHeader(canvas, sections[group].label, parent.paddingLeft, child.top - height, parent.width - parent.paddingRight, child.top, translation, 0f)
            }
        }
    }
    private fun drawHeader(canvas: Canvas, text: String, left: Int, top: Int, right: Int, bottom: Int, translation: Int, fraction: Float) {
        val y = top + translation
        val edge = bottom + translation
        val color = if (context.palette.night) 0xFF111111.toInt() else 0xFFEEEEEE.toInt()
        paint.color = Color.argb((fraction * 255).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
        val edgeMargin = margin - (1f - fraction) * slide
        val width = paint.measureText(text)
        val pillWidth = width + horizontalPadding * 2f
        val radius = horizontalPadding.toFloat()
        val start = if (rtl) right - edgeMargin - pillWidth else left + edgeMargin
        val end = start + pillWidth
        val rectTop = (y + topInset).toFloat()
        val rectBottom = edge.toFloat()
        if (fraction > 0f) touchBounds.set(start, rectTop, end, rectBottom)
        canvas.drawRoundRect(start, rectTop, end, rectBottom, radius, radius, paint)
        paint.color = context.palette.secondary
        paint.getTextBounds(text, 0, text.length, textBounds)
        val verticalOffset = if (textBounds.isEmpty) (paint.descent() + paint.ascent()) / 2f else textBounds.exactCenterY()
        val baseline = (rectTop + rectBottom) / 2f - verticalOffset
        canvas.drawText(text, if (rtl) end - horizontalPadding else start + horizontalPadding, baseline, paint)
    }
    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean =
        e.actionMasked == MotionEvent.ACTION_DOWN && rv.childCount > 0 && touchBounds.contains(e.x, e.y)
    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) = Unit
    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
}
