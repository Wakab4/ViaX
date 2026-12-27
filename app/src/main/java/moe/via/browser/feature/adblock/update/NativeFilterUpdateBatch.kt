package moe.via.browser.feature.adblock.update

import android.content.Context
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.core.logging.NativeLog
import moe.via.browser.feature.adblock.AdblockEngine
import moe.via.browser.feature.adblock.FilterSubscription
import moe.via.browser.feature.adblock.FilterSubscriptions
import moe.via.browser.feature.adblock.data.NativeFilterSubscriptionStore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class NativeFilterUpdateBatch(private val context: Context, private val repository: FilterSubscriptions,
    private val preferences: NativeFilterUpdatePreferences) {
    fun start(cutoff: Long, finished: (Long) -> Unit) {
        BrowserExecutors.io.execute {
            val targets = mutableListOf<FilterSubscription>()
            var oldest = Long.MAX_VALUE
            try {
                for (item in repository.all()) {
                    if (!item.enabled) continue
                    val updated = item.updated
                    oldest = minOf(oldest, updated)
                    if (updated <= cutoff) targets.add(item)
                }
            } catch (error: Exception) {
                NativeLog.warn("FilterUpdater", "Read subscriptions: ${error.javaClass.simpleName}")
                finished(System.currentTimeMillis())
                return@execute
            }
            if (targets.isEmpty()) {
                // An empty check must not postpone the first subscription that will become due.
                finished(minOf(oldest, System.currentTimeMillis()))
                return@execute
            }
            val remaining = AtomicInteger(targets.size)
            val failed = AtomicBoolean(false)
            fun complete() {
                try {
                    if (repository.all().isEmpty()) return
                    AdblockEngine.changed(context)
                    if (!failed.get()) preferences.completedAt = System.currentTimeMillis()
                } catch (error: Exception) {
                    NativeLog.warn("FilterUpdater", "Reload subscriptions: ${error.javaClass.simpleName}")
                } finally {
                    finished(System.currentTimeMillis())
                }
            }
            targets.forEach { item ->
                BrowserExecutors.io.execute {
                    try {
                        val downloaded = NativeFilterUpdateWorker.update(context, item)
                        if (!downloaded) failed.set(true)
                        if (downloaded) NativeFilterSubscriptionStore.get(context).updateMetadata(item)
                        NativeLog.debug("FilterUpdater", "Update ${item.url}: $downloaded")
                    } catch (error: Exception) {
                        failed.set(true)
                        NativeLog.warn("FilterUpdater", "Automatic update: ${error.javaClass.simpleName}")
                    } finally {
                        if (remaining.decrementAndGet() == 0) complete()
                    }
                }
            }
        }
    }
}
