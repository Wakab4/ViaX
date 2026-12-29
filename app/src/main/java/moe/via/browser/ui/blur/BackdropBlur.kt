package moe.via.browser.ui.blur

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.RequiresApi
import moe.via.browser.ui.theme.palette
import java.util.function.Consumer

interface BlurSourceOwner {
    val blurSource: BlurSource?
}

interface BlurBackdropOwner {
    val blurBackdrop: BlurBackdrop?
}

object BackdropBlur {
    fun windowRadius(): Int = if (Build.MANUFACTURER.let {
        it.equals("OPPO", true) || it.equals("OnePlus", true) || it.equals("realme", true)
    }) 200 else 50

    fun surfaceAlpha(night: Boolean): Int = if (night) 216 else 204

    fun bindSurface(
        view: View,
        fallbackColor: Int,
        topRadiusPx: Float,
        bottomRadiusPx: Float = topRadiusPx,
        blurredBaseColor: Int = view.context.palette.panel,
        blurredAlpha: Int = surfaceAlpha(view.context.palette.night),
    ): GradientDrawable {
        val radii = floatArrayOf(
            topRadiusPx, topRadiusPx, topRadiusPx, topRadiusPx,
            bottomRadiusPx, bottomRadiusPx, bottomRadiusPx, bottomRadiusPx,
        )
        val blurredColor = (blurredBaseColor and 0x00FFFFFF) or
            ((((Color.alpha(blurredBaseColor) * blurredAlpha + 127) / 255) and 0xFF) shl 24)
        val drawable = GradientDrawable().apply {
            cornerRadii = radii
            setColor(fallbackColor)
        }
        view.background = drawable
        val backdrop = (view as? BlurBackdropOwner)?.blurBackdrop
        if (backdrop != null && Build.VERSION.SDK_INT >= 31) {
            backdrop.setCornerRadii(topRadiusPx, bottomRadiusPx)
            backdrop.setListener { active -> drawable.setColor(if (active) blurredColor else fallbackColor) }
        } else {
            view.clipToOutline = true
        }
        return drawable
    }
}

@RequiresApi(31)
class BlurSource(
    val view: View,
    private val clipToBounds: Boolean,
    private val drawSuper: (Canvas) -> Unit,
) {
    private val location = IntArray(2)
    val renderNode = RenderNode("Backdrop source")
    private var consumers = 0

    fun retain() {
        if (++consumers == 1) {
            renderNode.setUseCompositingLayer(clipToBounds, null)
            view.invalidate()
        }
    }

    fun release() {
        if (--consumers <= 0) {
            consumers = 0
            renderNode.setUseCompositingLayer(false, null)
            renderNode.discardDisplayList()
            view.invalidate()
        }
    }

    fun draw(canvas: Canvas) {
        if (consumers > 0 && canvas.isHardwareAccelerated && view.width > 0 && view.height > 0) {
            renderNode.setPosition(0, 0, view.width, view.height)
            val recording = renderNode.beginRecording()
            try {
                drawSuper(recording)
            } finally {
                renderNode.endRecording()
            }
            canvas.drawRenderNode(renderNode)
        } else {
            drawSuper(canvas)
        }
    }

    fun boundsRelativeTo(consumerLocation: IntArray, out: Rect) {
        if (!view.isShown || view.width <= 0 || view.height <= 0) {
            out.setEmpty()
            return
        }
        view.getLocationInWindow(location)
        val left = location[0] - consumerLocation[0]
        val top = location[1] - consumerLocation[1]
        out.set(left, top, left + view.width, top + view.height)
    }
}

class BlurSourceFrameLayout(context: Context) : FrameLayout(context), BlurSourceOwner {
    override val blurSource: BlurSource? = if (Build.VERSION.SDK_INT >= 31) {
        BlurSource(this, clipToBounds = true) { super.dispatchDraw(it) }
    } else null

    override fun dispatchDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 31 && blurSource != null) blurSource.draw(canvas)
        else super.dispatchDraw(canvas)
    }
}

class BlurSourceView(context: Context) : View(context), BlurSourceOwner {
    var contentDrawable: Drawable? = null
        set(value) {
            field = value
            invalidate()
        }

    override val blurSource: BlurSource? = if (Build.VERSION.SDK_INT >= 31) {
        BlurSource(this, clipToBounds = false) { canvas ->
            contentDrawable?.let { d ->
                d.setBounds(0, 0, width, height)
                d.draw(canvas)
            }
        }
    } else null

    override fun onDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 31 && blurSource != null) blurSource.draw(canvas)
        else contentDrawable?.let { d -> d.setBounds(0, 0, width, height); d.draw(canvas) }
    }
}

@RequiresApi(31)
class BlurBackdrop(
    private val view: View,
    private val drawSuper: (Canvas) -> Unit,
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private val padding = 34
    private val panelNode = RenderNode("Panel backdrop").apply {
        setUseCompositingLayer(true, null)
        setRenderEffect(RenderEffect.createBlurEffect(16.6667f, 16.6667f, Shader.TileMode.CLAMP))
    }
    private val selfLocation = IntArray(2)
    private val tempRect = Rect()
    private val clipPath = Path()
    private val clipBounds = RectF()
    private var topRadius = 0f
    private var bottomRadius = 0f
    private var clipWidth = -1
    private var clipHeight = -1
    private var sources: ArrayList<BlurSource>? = null
    private var sourceRects: Array<Rect>? = null
    private var listener: ((Boolean) -> Unit)? = null
    private var windowManager: WindowManager? = null
    private var crossWindowBlur = false
    private var active = false
    private var enabled = true
    private val crossWindowListener = Consumer<Boolean> { value ->
        crossWindowBlur = value
        view.invalidate()
    }

    init {
        view.setWillNotDraw(false)
        view.addOnAttachStateChangeListener(this)
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        view.invalidate()
    }

    fun setCornerRadii(top: Float, bottom: Float) {
        if (topRadius != top || bottomRadius != bottom) {
            topRadius = top
            bottomRadius = bottom
            clipWidth = -1
            clipHeight = -1
            view.invalidate()
        }
    }

    fun setListener(callback: ((Boolean) -> Unit)?) {
        listener = callback
        callback?.invoke(active)
    }

    override fun onViewAttachedToWindow(v: View) {
        if (!v.isHardwareAccelerated) return
        val wm = v.context.getSystemService(WindowManager::class.java) ?: return
        windowManager = wm
        crossWindowBlur = wm.isCrossWindowBlurEnabled
        wm.addCrossWindowBlurEnabledListener(v.context.mainExecutor, crossWindowListener)
        v.viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onViewDetachedFromWindow(v: View) {
        val wm = windowManager ?: return
        wm.removeCrossWindowBlurEnabledListener(crossWindowListener)
        windowManager = null
        crossWindowBlur = false
        v.viewTreeObserver.removeOnPreDrawListener(this)
        setActive(false)
        sources = null
        sourceRects = null
    }

    override fun onPreDraw(): Boolean {
        val eligible = enabled && crossWindowBlur && view.isShown &&
            view.windowVisibility == View.VISIBLE && view.width > 0 && view.height > 0
        if (eligible && sources == null) {
            discoverSources()
            if (sources.isNullOrEmpty()) {
                view.viewTreeObserver.removeOnPreDrawListener(this)
            }
        }
        val list = sources
        val rects = sourceRects
        if (!eligible || list.isNullOrEmpty() || rects == null) {
            setActive(false)
            return true
        }
        view.getLocationInWindow(selfLocation)
        val halo = padding * 3
        val rightLimit = div3Ceil(view.width) * 3 + halo
        val bottomLimit = div3Ceil(view.height) * 3 + halo
        var changed = false
        var anyVisible = false
        for (i in list.indices) {
            val source = list[i]
            source.boundsRelativeTo(selfLocation, tempRect)
            if (!tempRect.isEmpty && !tempRect.intersects(-halo, -halo, rightLimit, bottomLimit)) {
                tempRect.setEmpty()
            }
            if (!tempRect.isEmpty) anyVisible = true
            val previous = rects[i]
            if (previous.isEmpty != tempRect.isEmpty) {
                if (tempRect.isEmpty) source.release() else source.retain()
                previous.set(tempRect)
                changed = true
            } else if (previous != tempRect) {
                previous.set(tempRect)
                changed = true
            }
        }
        if (changed) {
            panelNode.discardDisplayList()
            view.invalidate()
        }
        setActive(anyVisible)
        return true
    }

    fun draw(canvas: Canvas) {
        val outer = canvas.save()
        if (topRadius > 0f || bottomRadius > 0f) {
            updateClipPath(view.width, view.height)
            canvas.clipPath(clipPath)
        }
        val list = sources
        val rects = sourceRects
        if (active && canvas.isHardwareAccelerated && list != null && rects != null) {
            val downW = div3Ceil(view.width)
            val downH = div3Ceil(view.height)
            val moved = panelNode.setPosition(-padding, -padding, downW + padding, downH + padding)
            if (moved || !panelNode.hasDisplayList()) {
                val recording = panelNode.beginRecording()
                try {
                    recording.translate(padding.toFloat(), padding.toFloat())
                    recording.scale(1f / 3f, 1f / 3f)
                    for (i in list.indices) {
                        val rect = rects[i]
                        if (!rect.isEmpty) {
                            val save = recording.save()
                            recording.translate(rect.left.toFloat(), rect.top.toFloat())
                            recording.drawRenderNode(list[i].renderNode)
                            recording.restoreToCount(save)
                        }
                    }
                } finally {
                    panelNode.endRecording()
                }
            }
            val inner = canvas.save()
            canvas.clipRect(0, 0, view.width, view.height)
            canvas.scale(3f, 3f)
            canvas.drawRenderNode(panelNode)
            canvas.restoreToCount(inner)
        }
        drawSuper(canvas)
        canvas.restoreToCount(outer)
    }

    private fun updateClipPath(width: Int, height: Int) {
        if (width == clipWidth && height == clipHeight) return
        clipWidth = width
        clipHeight = height
        clipPath.rewind()
        if (width <= 0 || height <= 0) return
        clipBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        clipPath.addRoundRect(
            clipBounds,
            floatArrayOf(
                topRadius, topRadius, topRadius, topRadius,
                bottomRadius, bottomRadius, bottomRadius, bottomRadius,
            ),
            Path.Direction.CW,
        )
    }

    private fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        listener?.invoke(value)
        if (!value) {
            val list = sources
            val rects = sourceRects
            if (list != null && rects != null) {
                for (i in list.indices) {
                    if (!rects[i].isEmpty) {
                        list[i].release()
                        rects[i].setEmpty()
                    }
                }
            }
            panelNode.discardDisplayList()
        }
        view.invalidate()
    }

    private fun discoverSources() {
        val collected = ArrayList<BlurSource>()
        var current: View = view
        while (true) {
            val parent = current.parent as? ViewGroup ?: break
            val index = parent.indexOfChild(current)
            for (i in index - 1 downTo 0) {
                val sibling = parent.getChildAt(i)
                if (sibling.visibility == View.VISIBLE) collectFrom(sibling, collected)
            }
            if (parent.id == android.R.id.content) break
            current = parent
        }
        collected.reverse()
        sources = collected
        sourceRects = Array(collected.size) { Rect() }
    }

    private fun collectFrom(target: View, out: ArrayList<BlurSource>) {
        if (target is BlurBackdropOwner || target.visibility != View.VISIBLE) return
        if (target is BlurSourceOwner) {
            target.blurSource?.let(out::add)
            return
        }
        if (target is ViewGroup) {
            for (i in target.childCount - 1 downTo 0) {
                collectFrom(target.getChildAt(i), out)
            }
        }
    }

    private fun div3Ceil(value: Int): Int = (value + 2) / 3
}

open class BlurFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr), BlurBackdropOwner {
    final override val blurBackdrop: BlurBackdrop? = if (Build.VERSION.SDK_INT >= 31) {
        BlurBackdrop(this) { super.draw(it) }
    } else null

    override fun draw(canvas: Canvas) {
        val backdrop = blurBackdrop
        if (Build.VERSION.SDK_INT >= 31 && backdrop != null) backdrop.draw(canvas)
        else super.draw(canvas)
    }
}

open class BlurLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr), BlurBackdropOwner {
    final override val blurBackdrop: BlurBackdrop? = if (Build.VERSION.SDK_INT >= 31) {
        BlurBackdrop(this) { super.draw(it) }
    } else null

    override fun draw(canvas: Canvas) {
        val backdrop = blurBackdrop
        if (Build.VERSION.SDK_INT >= 31 && backdrop != null) backdrop.draw(canvas)
        else super.draw(canvas)
    }
}
