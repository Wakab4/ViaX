package moe.via.browser.core.localization

import android.content.Context
import androidx.annotation.StringRes

/** Resolves app-language strings for work that can outlive an Activity. */
internal object AppStrings {
    private lateinit var application: Context

    fun initialize(context: Context) {
        application = context.applicationContext
    }

    fun getString(@StringRes resource: Int, vararg args: Any): String {
        val context = SettingsContext.wrap(application)
        return if (args.isEmpty()) context.getString(resource) else context.getString(resource, *args)
    }
}
