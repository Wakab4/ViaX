package moe.via.browser.feature.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.adblock.update.NativeFilterUpdateBatch
import moe.via.browser.feature.adblock.update.NativeFilterUpdatePreferences
import moe.via.browser.feature.adblock.update.NativeFilterUpdateWorker

class FilterSubscriptionUpdater private constructor(context: Context) {
    private val app = context.applicationContext
    private val repository = FilterSubscriptions(app)
    private val automatic = NativeFilterUpdateBatch(app, repository, NativeFilterUpdatePreferences(app))
    private val main = Handler(Looper.getMainLooper())
    fun update(item: FilterSubscription, completed: (Result<Boolean>) -> Unit) {
        val requested = item.copy()
        BrowserExecutors.io.execute {
            val result = runCatching {
                val store = moe.via.browser.feature.adblock.data.NativeFilterSubscriptionStore.get(app)
                val saved = NativeFilterUpdateWorker.update(app, requested) && store.updateMetadata(requested)
                if (saved) AdblockEngine.changed(app)
                saved
            }
            main.post {
                if (result.getOrNull() == true && item.id == requested.id && item.url == requested.url) {
                    item.title = requested.title; item.homepage = requested.homepage; item.license = requested.license
                    item.count = requested.count
                }
                completed(result)
            }
        }
    }
    fun maybeUpdate() = automatic.start()
    companion object {
        @Volatile private var instance: FilterSubscriptionUpdater? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: FilterSubscriptionUpdater(context.applicationContext).also { instance = it } }
    }
}
