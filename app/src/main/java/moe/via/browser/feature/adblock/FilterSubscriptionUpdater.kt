package moe.via.browser.feature.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.adblock.update.NativeFilterUpdateBatch
import moe.via.browser.feature.adblock.update.NativeFilterUpdatePreferences
import moe.via.browser.feature.adblock.update.NativeFilterUpdateWorker

class FilterSubscriptionUpdater private constructor(context: Context) : DefaultLifecycleObserver {
    private val app = context.applicationContext
    private val repository = FilterSubscriptions(app)
    private val preferences = NativeFilterUpdatePreferences(app)
    private val automatic = NativeFilterUpdateBatch(app, repository, preferences)
    private val main = Handler(Looper.getMainLooper())
    private val check = Runnable { schedule() }
    private var resumedWindows = 0
    private var running = false
    private val subscriptionsUpdated = MutableLiveData<Unit>()

    override fun onResume(owner: LifecycleOwner) {
        if (++resumedWindows == 1) schedule()
    }

    override fun onPause(owner: LifecycleOwner) {
        if (--resumedWindows == 0) main.removeCallbacks(check)
    }

    internal fun setInterval(millis: Long) {
        preferences.interval = millis
        schedule()
    }

    private fun schedule(lastCheck: Long = 0L) {
        main.removeCallbacks(check)
        if (resumedWindows == 0 || running) return
        val period = preferences.activeInterval ?: return
        val cutoff = System.currentTimeMillis() - period
        val remaining = maxOf(lastCheck, preferences.completedAt) - cutoff
        if (remaining > 0) {
            main.postDelayed(check, remaining)
            return
        }
        running = true
        automatic.start(cutoff) { checkedAt ->
            main.post {
                running = false
                schedule(checkedAt)
                subscriptionsUpdated.value = Unit
            }
        }
    }

    internal fun observeUpdates(owner: LifecycleOwner, subscriptions: FilterSubscriptions, render: () -> Unit) {
        subscriptionsUpdated.observe(owner) {
            val saved = repository.all().associateBy { it.id }
            for (item in subscriptions.all()) saved[item.id]?.let { applyMetadata(item, it) }
            render()
        }
    }

    private fun applyMetadata(item: FilterSubscription, saved: FilterSubscription) {
        if (item.id != saved.id || item.url != saved.url) return
        item.title = saved.title
        item.homepage = saved.homepage
        item.license = saved.license
        item.count = saved.count
    }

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
                if (result.getOrNull() == true) applyMetadata(item, requested)
                completed(result)
            }
        }
    }
    companion object {
        @Volatile private var instance: FilterSubscriptionUpdater? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: FilterSubscriptionUpdater(context.applicationContext).also { instance = it } }
    }
}
