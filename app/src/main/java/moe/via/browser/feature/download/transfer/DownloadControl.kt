package moe.via.browser.feature.download.transfer

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import moe.via.browser.feature.download.model.DownloadState

class DownloadControl private constructor(private val parent: DownloadControl?) {
    constructor() : this(null)
    private val connections = ConcurrentHashMap.newKeySet<HttpURLConnection>()
    private val requested = AtomicReference<DownloadState?>()
    private val aborted = AtomicBoolean()
    val requestedState: DownloadState? get() = requested.get() ?: parent?.requestedState
    fun pause() { requested.compareAndSet(null, DownloadState.PAUSED); abort() }
    fun cancel() { requested.set(DownloadState.CANCELED); abort() }
    internal fun abort() { aborted.set(true); connections.forEach(HttpURLConnection::disconnect) }
    internal fun fork() = DownloadControl(this)
    internal fun check() {
        parent?.check()
        if (aborted.get() || requested.get() != null || Thread.currentThread().isInterrupted) throw TransferStopped()
    }
    private fun track(connection: HttpURLConnection) { connections.add(connection); parent?.track(connection) }
    private fun untrack(connection: HttpURLConnection) { connections.remove(connection); parent?.untrack(connection) }
    internal fun attach(connection: HttpURLConnection) {
        track(connection)
        try { check() } catch (error: Exception) { detach(connection); throw error }
    }
    internal fun release(connection: HttpURLConnection) { untrack(connection) }
    internal fun detach(connection: HttpURLConnection) { release(connection); connection.disconnect() }
}
internal class TransferStopped : IOException(AppStrings.getString(R.string.ui_download_stopped))
