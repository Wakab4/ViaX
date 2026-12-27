package moe.via.browser.feature.adblock.update

import android.content.Context
import java.util.concurrent.TimeUnit

internal class NativeFilterUpdatePreferences(context: Context) {
    private val values = context.applicationContext.getSharedPreferences("browser", Context.MODE_PRIVATE)
    var interval: Long
        get() = values.getLong("updater_filter_subscriptions", 0L)
        set(value) { values.edit().putLong("updater_filter_subscriptions", value).apply() }
    var completedAt: Long
        get() = values.getLong("updated_filter_subscriptions", 0L)
        set(value) { values.edit().putLong("updated_filter_subscriptions", value).apply() }
    val activeInterval: Long? get() = interval.takeIf { it >= TimeUnit.HOURS.toMillis(1) }
}
