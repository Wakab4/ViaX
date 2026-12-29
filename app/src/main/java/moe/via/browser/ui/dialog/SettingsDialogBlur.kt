package moe.via.browser.ui.dialog

import android.app.Dialog
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import moe.via.browser.storage.preferences.BrowserNightMode
import moe.via.browser.ui.blur.BackdropBlur
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.function.Consumer

/** Via 7.7.0 Lgf: card-only window background blur (50px / 200px OPPO-family), zero behind/full-screen blur. */
internal object SettingsDialogBlur {
    private val bindings = WeakHashMap<Window, WeakReference<Binding>>()
    fun attach(dialog: Dialog): AutoCloseable {
        if (Build.VERSION.SDK_INT < 31) return AutoCloseable {}
        val window = dialog.window ?: return AutoCloseable {}
        val binding = bindings[window]?.get()?.takeUnless { it.closed }
            ?: Binding(dialog, window).also { bindings[window] = WeakReference(it) }
        return binding.retain()
    }
    private class Binding(dialog: Dialog, private val window: Window) : View.OnAttachStateChangeListener {
        private val root = window.decorView
        private val manager = window.windowManager
        private val behind = dialog !is BrowserDialog || !dialog.isAnchored
        private val originalBackground = root.background?.mutate()?.also { root.background = it }
        private val originalAlpha = originalBackground?.alpha ?: 255
        private val originalDim = window.attributes.dimAmount
        private val originalFlags = window.attributes.flags
        private val blurChanged = Consumer<Boolean> { update() }
        private var registered = false
        private var references = 0
        var closed = false
            private set
        init {
            root.addOnAttachStateChangeListener(this)
            if (root.isAttachedToWindow) register()
            update()
        }
        fun retain(): AutoCloseable {
            references++; var released = false
            return AutoCloseable { if (!released) { released = true; references--; if (references <= 0) close() } }
        }
        private fun register() {
            if (registered || closed || Build.VERSION.SDK_INT < 31) return
            registered = true
            manager.addCrossWindowBlurEnabledListener(root.context.mainExecutor, blurChanged)
        }
        private fun update() {
            if (closed || Build.VERSION.SDK_INT < 31) return
            val night = BrowserNightMode.isNight(root.context)
            val active = manager.isCrossWindowBlurEnabled && (!root.isAttachedToWindow || root.isHardwareAccelerated)
            originalBackground?.alpha = if (active) BackdropBlur.surfaceAlpha(night) else originalAlpha
            originalBackground?.invalidateSelf()
            window.setBackgroundBlurRadius(if (active) BackdropBlur.windowRadius() else 0)
            if (behind) {
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(.2f)
            } else if (root.isAttachedToWindow) {
                window.attributes = window.attributes
            }
            root.invalidate()
        }
        private fun restore() {
            if (Build.VERSION.SDK_INT < 31) return
            window.setBackgroundBlurRadius(0)
            window.attributes = window.attributes.apply {
                dimAmount = originalDim
                flags = (flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()) or
                    (originalFlags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
            originalBackground?.alpha = originalAlpha
        }
        override fun onViewAttachedToWindow(view: View) { register(); update() }
        override fun onViewDetachedFromWindow(view: View) = close()
        private fun close() {
            if (closed) return
            closed = true
            root.removeOnAttachStateChangeListener(this)
            if (registered && Build.VERSION.SDK_INT >= 31) manager.removeCrossWindowBlurEnabledListener(blurChanged)
            registered = false
            restore(); bindings.remove(window)
        }
    }
}
