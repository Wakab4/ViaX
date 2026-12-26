package moe.via.browser.feature.translation.ui

import android.view.Gravity
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RelativeLayout
import android.widget.TextView
import moe.via.browser.R
import moe.via.browser.feature.translation.TranslationLanguages
import moe.via.browser.feature.translation.TranslationPreferences
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette
import moe.via.browser.ui.settings.NativeSettingViews

/** Page translation options keep their values together while a provider or language is selected. */
internal class PageTranslationDialog(private val activity: ThemedActivity,
    private val preferences: TranslationPreferences, private val url: String,
    private val restore: () -> Unit, private val translate: () -> Unit) {
    private var target = preferences.pageTarget
    private var bilingual = preferences.bilingual
    private var provider = preferences.pageProvider
    private var popup: PopupMenu? = null
    private val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(16), 0, activity.dp(16), 0)
    }
    private val automatic = NativeSettingViews.Radio(activity).apply {
        setPadding(0, 0, 0, 0)
        title.setText(R.string.ui_page_translation_automatic)
        title.textSize = 12f
        title.setTextColor(activity.palette.secondary)
        title.layoutParams = (title.layoutParams as RelativeLayout.LayoutParams).apply { addRule(RelativeLayout.CENTER_VERTICAL) }
        detail.visibility = android.view.View.GONE
        check.isChecked = preferences.automatic(url)
        setOnClickListener { check.isChecked = !check.isChecked }
        setBackgroundResource(R.drawable.dialog_button_feedback)
    }

    fun show() {
        val languages = TranslationLanguages(activity).targets
        val targetValue = row(R.string.ui_page_translation_language)
        targetValue.text = languages.firstOrNull { it.code == target }?.label ?: target
        (targetValue.parent as LinearLayout).setOnClickListener {
            choose(targetValue, languages.map { it.label }) { index ->
                target = languages[index].code
                targetValue.text = languages[index].label
            }
        }
        val modes = listOf(activity.getString(R.string.ui_page_translation_only), activity.getString(R.string.ui_page_translation_bilingual))
        val modeValue = row(R.string.ui_page_translation_mode)
        modeValue.text = modes[if (bilingual) 1 else 0]
        (modeValue.parent as LinearLayout).setOnClickListener {
            choose(modeValue, modes) { index -> bilingual = index == 1; modeValue.text = modes[index] }
        }
        val providers = listOf("Microsoft", "Google")
        val providerValue = row(R.string.ui_page_translation_provider)
        providerValue.text = providers[provider]
        (providerValue.parent as LinearLayout).setOnClickListener {
            choose(providerValue, providers) { index -> provider = index; providerValue.text = providers[index] }
        }
        body.addView(automatic, LinearLayout.LayoutParams(-1, activity.dp(48)))
        val dialog = BrowserDialog(activity, activity.getString(R.string.ui_page_translation_title)).custom(body)
            .neutral(activity.getString(R.string.ui_page_translation_restore)) { restore(); true }
            .negative()
            .positive(activity.getString(R.string.ref_menu_translate)) {
                preferences.pageTarget = target
                preferences.bilingual = bilingual
                preferences.pageProvider = provider
                preferences.automatic(url, automatic.check.isChecked)
                translate()
                true
            }
        dialog.findViewById<TextView>(R.id.dialog_neutral)?.setTextColor(activity.getColor(R.color.dialog_destructive))
        activity.dialogScope.show(dialog) { popup?.dismiss(); popup = null }
    }

    private fun row(label: Int): TextView {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.dialog_button_feedback)
        }
        row.addView(text().apply { setText(label) }, LinearLayout.LayoutParams(0, -1, 1f))
        val value = text().apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        row.addView(value, LinearLayout.LayoutParams(-2, -1))
        body.addView(row, LinearLayout.LayoutParams(-1, activity.dp(48)))
        return value
    }

    private fun text() = NativeTypography.text(activity).apply {
        textSize = 14f
        setTextColor(activity.palette.text)
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine()
    }

    private fun choose(anchor: TextView, labels: List<String>, selected: (Int) -> Unit) {
        popup?.dismiss()
        popup = PopupMenu(activity, anchor, Gravity.END).apply {
            labels.forEachIndexed { index, label -> menu.add(0, index, index, label) }
            setOnMenuItemClickListener { selected(it.itemId); true }
            show()
        }
    }
}
