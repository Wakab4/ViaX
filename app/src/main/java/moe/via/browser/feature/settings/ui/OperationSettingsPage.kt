package moe.via.browser.feature.settings.ui

import moe.via.browser.ui.theme.fonts.NativeTypography

import android.content.res.ColorStateList
import android.view.Gravity
import android.graphics.drawable.GradientDrawable
import moe.via.browser.ui.settings.NativeSettingViews
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import moe.via.browser.R
import moe.via.browser.feature.settings.SettingsItem
import moe.via.browser.feature.settings.SettingsRoute
import moe.via.browser.storage.preferences.ActionBinding
import moe.via.browser.storage.preferences.NativeAction
import moe.via.browser.ui.components.BrowserMessage
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.components.touchFeedback
import moe.via.browser.ui.theme.palette

internal class OperationSettingsPage(private val host: SettingsHost, private val selectAction: (ActionBinding) -> Unit) {
    private val prefs get() = host.preferences
    fun rows(): List<SettingsItem> = with(host) { listOf(
        toggle(1, host.text(R.string.settings_swipe_navigation), prefs.swipeNavigation) { prefs.swipeNavigation = it },
        toggle(2, host.text(R.string.settings_volume_paging), prefs.volumePaging) { prefs.volumePaging = it },
        link(4, host.text(R.string.settings_video_page), SettingsRoute.VIDEO_GESTURES),
        link(3, host.text(R.string.settings_keyboard), SettingsRoute.KEYBOARD),
        SettingsItem.content("toolbar", Unit) { bindingPreview(floating = false) },
        SettingsItem.content("fab", ActionBinding.floating.map(prefs::action)) { bindingPreview(floating = true) }
    ) }

    fun videoGestures(): List<SettingsItem> = buildList {
        val enabled = prefs.videoGestures
        add(SettingsItem.toggle(0, host.text(R.string.settings_video_gestures), enabled,
            host.text(R.string.settings_video_gestures_detail)) { prefs.videoGestures = it })
        add(SettingsItem.section(host.text(R.string.settings_gestures)))
        listOf(R.string.settings_video_seek, R.string.settings_video_hold,
            R.string.settings_video_volume, R.string.settings_video_brightness).forEachIndexed { index, label ->
            val bit = 1 shl index
            add(SettingsItem.toggle(bit, host.text(label), prefs.disabledVideoGestures and bit == 0, enabled = enabled) { checked ->
                val mask = prefs.disabledVideoGestures
                prefs.disabledVideoGestures = if (checked) mask and bit.inv() else mask or bit
            })
        }
    }

    private fun bindingPreview(floating: Boolean): LinearLayout {
        val activity = host.activity
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(20))
        }
        body.addView(NativeSettingViews.label(activity).apply {
            text = host.text(if (floating) R.string.settings_floating_button else R.string.settings_toolbar_label)
        })
        body.addView(NativeSettingViews.label(activity, true).apply {
            text = host.text(if (floating) R.string.settings_floating_help else R.string.settings_gesture_preview_help)
        })
        val bar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val tools = listOf(R.drawable.ref_ic_back, R.drawable.ref_ic_forward, R.drawable.ref_ic_home, R.drawable.ref_ic_tabs, R.drawable.ref_ic_menu)
        val bindings = if (floating) ActionBinding.floating else listOf(ActionBinding.LONG_PRESS_BACK,
            ActionBinding.LONG_PRESS_FORWARD, ActionBinding.LONG_PRESS_HOME, ActionBinding.LONG_PRESS_TAB, ActionBinding.LONG_PRESS_MENU)
        bindings.forEachIndexed { index, binding ->
            val action = prefs.action(binding)
            val button = ImageView(activity).apply {
                setImageResource(if (floating) action.iconRes else tools[index])
                imageTintList = ColorStateList.valueOf(activity.palette.icon)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = activity.touchFeedback(18)
                contentDescription = host.text(if (floating) action.labelRes else binding.labelRes)
                setOnClickListener { selectAction(binding) }
                if (!floating) setOnLongClickListener {
                    BrowserMessage(activity).show(host.text(prefs.action(binding).labelRes), host.text(R.string.settings_modify)) {
                        selectAction(binding)
                    }
                    true
                }
            }
            val cell = if (binding == ActionBinding.LONG_PRESS_TAB) FrameLayout(activity).apply {
                addView(button, FrameLayout.LayoutParams(-1, -1))
                addView(NativeTypography.text(activity).apply {
                    text = "1"
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(activity.palette.text)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    NativeTypography.style(this, android.graphics.Typeface.BOLD)
                }, FrameLayout.LayoutParams(-1, -1))
            } else button
            bar.addView(cell, LinearLayout.LayoutParams(0, activity.dp(46), 1f))
        }
        val frame = if (floating) bar else OperationToolbar(activity, bar) { direction ->
            selectAction(if (direction > 0) ActionBinding.TOOLBAR_LEFT else ActionBinding.TOOLBAR_RIGHT)
        }
        frame.background = GradientDrawable().apply {
            cornerRadius = activity.dp(if (floating) 24 else 16).toFloat()
            setStroke(activity.dp(1), (activity.palette.text and 0xffffff) or 0x20000000)
        }
        body.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
        return body
    }

    fun actions(binding: ActionBinding): List<SettingsItem> = buildList {
        val groups = listOf(
            "" to listOf(0), host.text(R.string.settings_tab_actions) to listOf(5, 10, 11, 12, 13, 9, 16, 27),
            host.text(R.string.settings_feature_actions) to listOf(7, 30, 8, 23, 28, 26, 14, 15, 24, 25, 29),
            host.text(R.string.settings_address_actions) to listOf(4), host.text(R.string.settings_page_actions) to listOf(19, 1, 20, 6, 17, 18, 2, 3)
        )
        groups.forEach { (name, ids) ->
            if (name.isNotEmpty()) add(SettingsItem.section(name))
            ids.forEach { id ->
                val action = NativeAction.fromId(id)
                add(SettingsItem.toggle(id, host.text(action.labelRes), prefs.action(binding) == action,
                    updateCheckOnClick = false, iconRes = action.iconRes) {
                    prefs.setAction(binding, action)
                    host.command(SettingsCommand.ACTION_CHOSEN)
                })
            }
        }
    }
    fun keyboard(): List<SettingsItem> = listOf(
        "Ctrl + t" to host.text(R.string.ref_tab_switcher_new_tab), "Ctrl + Tab" to host.text(R.string.settings_action_next), "Ctrl + Shift + Tab" to host.text(R.string.settings_action_previous),
        "Alt + ←" to host.text(R.string.settings_action_back), "Alt + →" to host.text(R.string.settings_action_forward), "Ctrl + w" to host.text(R.string.settings_action_close_tab),
        "Alt + f" to host.text(R.string.settings_menu), "Ctrl + Shift + b" to host.text(R.string.ref_menu_bookmarks), "Ctrl + h" to host.text(R.string.ref_menu_history),
        "Ctrl + f" to host.text(R.string.ref_menu_find), "Ctrl + l" to host.text(R.string.settings_action_address), "F5 / Ctrl + r" to host.text(R.string.ref_menu_reload),
        "Ctrl + u" to host.text(R.string.ref_menu_source), "Ctrl + d" to host.text(R.string.ref_menu_add_bookmark)
    ).map { (key, action) -> SettingsItem.content(key, key to action) {
        LinearLayout(host.activity).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(NativeTypography.text(context).apply { text = key; textSize = 14f; setTextColor(context.palette.text); NativeTypography.style(this, android.graphics.Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(NativeTypography.text(context).apply { text = action; textSize = 14f; setTextColor(context.palette.text) }, LinearLayout.LayoutParams(-2, -2))
        }
    } }
}
