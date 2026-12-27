package moe.via.browser.feature.sync.sync

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import android.content.Context
import android.os.Handler
import android.os.Looper
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.sync.data.SyncRepository
import moe.via.browser.feature.sync.model.*
import moe.via.browser.feature.sync.network.SyncNetworkException
import moe.via.browser.feature.sync.network.SyncOperation
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean

/** No constructor traffic. Only explicit calls and the browser-resume hook can start a request. */
class SyncManager(context: Context, private val adapter: SyncDataAdapter = BrowserSyncDataAdapter(context)) : Closeable {
    private val repository = SyncRepository(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private val operations = ConcurrentHashMap.newKeySet<SyncOperation>()

    fun sync(
        mode: SyncMode = SyncMode.MERGE, force: Boolean = true,
        progress: (SyncProgress) -> Unit = {}, complete: (SyncReport) -> Unit
    ): SyncCall = execute<SyncReport>({ result -> complete(result.getOrElse { SyncReport(error = safeError(it).message) }) }) { operation ->
        webDav(mode, force, automatic = false, operation = operation, progress = progress)
    }

    /** Foreground lifecycle trigger only; no service, scheduled job or background polling is registered. */
    fun onBrowserResume(complete: (SyncReport) -> Unit = {}): SyncCall =
        execute<SyncReport>({ result -> complete(result.getOrElse { SyncReport(error = safeError(it).message) }) }) { operation ->
            webDav(SyncMode.MERGE, force = false, automatic = true, operation = operation) {}
        }

    private fun webDav(
        mode: SyncMode, force: Boolean, automatic: Boolean, operation: SyncOperation, progress: (SyncProgress) -> Unit
    ): SyncReport {
        val profile = syncLocal(operation) { repository.webDav() }
        if (profile == null || !profile.configured) return if (automatic) SyncReport(skipped = true) else SyncReport(error = AppStrings.getString(R.string.ref_sync_page_no_configuration))
        if (automatic && !profile.autoSync) return SyncReport(skipped = true)
        if (profile.data.isEmpty()) return if (automatic) SyncReport(skipped = true) else SyncReport(error = AppStrings.getString(R.string.ui_sync_select_data))
        return SyncCoordinator(repository, adapter).run(profile, mode, force, operation) { state ->
            main.post { if (!closed.get() && !operation.isCancelled) progress(state) }
        }
    }

    private fun <T> execute(complete: (Result<T>) -> Unit, block: (SyncOperation) -> T): SyncCall {
        val operation = SyncOperation()
        if (closed.get()) { operation.cancel(); return operation }
        operations.add(operation)
        operation.cancelledAction = { operations.remove(operation) }
        val future = FutureTask {
            val result = runCatching { operation.check(); block(operation) }.fold(
                onSuccess = { Result.success(it) }, onFailure = { Result.failure<T>(safeError(it)) })
            operation.finish(); operations.remove(operation)
            main.post { if (!closed.get() && !operation.isCancelled) complete(result) }
        }
        operation.attach(future)
        if (closed.get()) operation.cancel() else BrowserExecutors.network.execute(future)
        return operation
    }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        operations.forEach(SyncOperation::cancel); operations.clear()
        BrowserExecutors.persistence.execute { adapter.close() }
    }
    private fun safeError(error: Throwable): Exception = when (error) {
        is SyncNetworkException -> error
        // URLs, account query fields and Authorization headers never enter a public error/log message.
        else -> Exception(AppStrings.getString(R.string.ui_sync_failed))
    }
}
