package moe.via.browser.feature.home.ui.favorites

import android.app.Dialog
import android.os.Build
import android.view.Gravity
import android.view.View
import moe.via.browser.R
import moe.via.browser.ui.blur.BackdropBlur
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.theme.palette
import java.util.function.Consumer

/** k8.a + h0.g3=2: 384dp ceiling and background blur only, without an Activity blur fallback. */
internal object FavoriteDialogWindow {
    fun bind(dialog: Dialog): AutoCloseable {
        val context = dialog.context
        val window = checkNotNull(dialog.window)
        val metrics = context.resources.displayMetrics
        window.attributes = window.attributes.apply {
            width = minOf(context.dp(384), minOf(metrics.widthPixels, metrics.heightPixels) - context.dp(72))
            gravity = Gravity.CENTER
        }
        if (Build.VERSION.SDK_INT < 31) return AutoCloseable {}
        val background = checkNotNull(context.getDrawable(R.drawable.browser_dialog_background)).mutate()
        window.setBackgroundDrawable(background)
        val root = window.decorView
        val manager = window.windowManager
        var registered = false
        val changed = Consumer<Boolean> { enabled ->
            val active = enabled && (!root.isAttachedToWindow || root.isHardwareAccelerated)
            background.alpha = if (active) BackdropBlur.surfaceAlpha(context.palette.night) else 255
            background.invalidateSelf()
            window.setDimAmount(if (active) .2f else .4f)
            window.setBackgroundBlurRadius(if (active) BackdropBlur.windowRadius() else 0)
            window.attributes = window.attributes
            root.invalidate()
        }
        fun register() { if (!registered) { registered = true; manager.addCrossWindowBlurEnabledListener(context.mainExecutor, changed) } }
        fun unregister() { if (registered) { registered = false; manager.removeCrossWindowBlurEnabledListener(changed) } }
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = register()
            override fun onViewDetachedFromWindow(view: View) = unregister()
        }
        root.addOnAttachStateChangeListener(attach)
        if (root.isAttachedToWindow) register()
        return AutoCloseable { root.removeOnAttachStateChangeListener(attach); unregister() }
    }
}
