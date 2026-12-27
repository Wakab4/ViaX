package moe.via.browser.feature.home.search

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.search.data.SearchPreferences
import moe.via.browser.feature.search.suggestions.SearchHistory
import moe.via.browser.feature.search.suggestions.SearchOnlineSuggestions
import moe.via.browser.feature.search.suggestions.SearchSuggestionRequest

/** ua.C1 uses online suggestions for text and process search history for an empty field. */
internal class HomeSearchSuggestions(context: Context) : AutoCloseable {
    private val preferences = SearchPreferences(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val cache = LruCache<String, List<String>>(128)
    private var request: SearchSuggestionRequest? = null
    private var scheduled: Runnable? = null
    private var closed = false

    fun query(text: String, privateMode: Boolean, callback: (List<String>) -> Unit) {
        cancel()
        if (closed) return
        if (text.isEmpty()) {
            val showHistory = preferences.suggestionMask and SearchPreferences.SEARCH_HISTORY != 0
            callback(if (showHistory) SearchHistory.suggestions().map { it.value } else emptyList())
            return
        }
        val query = text.trim()
        val provider = SearchOnlineSuggestions.provider(query, if (privateMode) null else preferences.engineId)
            ?: return callback(emptyList())
        val key = "$provider:$query"
        cache.get(key)?.let { return callback(it) }
        val pending = SearchSuggestionRequest()
        request = pending
        val start = Runnable {
            scheduled = null
            BrowserExecutors.network.execute {
                val words = runCatching {
                    SearchOnlineSuggestions.fetch(query, provider, pending)?.map { it.value }
                }.getOrNull()
                main.post {
                    if (closed || request !== pending || pending.cancelled.get()) return@post
                    if (words != null) cache.put(key, words)
                    callback(words.orEmpty())
                }
            }
        }
        scheduled = start
        main.postDelayed(start, 200L)
    }

    fun cancel() {
        scheduled?.let(main::removeCallbacks)
        scheduled = null
        request?.cancel()
        request = null
    }
    override fun close() { closed = true; cancel(); cache.evictAll() }
}
