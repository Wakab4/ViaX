package moe.via.browser.app.startup

import androidx.activity.ComponentActivity
import moe.via.browser.feature.adblock.AdblockEngine
import moe.via.browser.feature.adblock.FilterSubscriptionUpdater
import moe.via.browser.feature.scripts.data.ScriptUpdater

internal object BrowserUpdateTasks {
    fun start(activity: ComponentActivity) {
        AdblockEngine.start(activity)
        activity.lifecycle.addObserver(FilterSubscriptionUpdater.get(activity))
        ScriptUpdater.get(activity).maybeUpdate()
    }
}
