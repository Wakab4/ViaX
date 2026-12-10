package moe.via.browser.feature.download.transfer

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadPart

/** Keep the available connections busy and recover parallelism after a transient failure. */
internal class DownloadTransferGroup(private val repository: DownloadRepository, private val sink: DownloadSink,
    private val control: DownloadControl, private val networkAvailable: () -> Boolean,
    private val speed: DownloadSpeed, private val changed: (Long) -> Unit) {
    private data class Work(val partIndex: Int, val failures: Int)
    private data class Attempt(val work: Work, val control: DownloadControl)

    fun run(prepared: PreparedDownload) {
        val pending = ArrayDeque(prepared.parts.filterNot { it.complete })
        if (pending.isEmpty()) return
        val output = try { sink.open(0) } catch (error: Exception) { throw DownloadFailure(12, cause = error) }
        output.use { run(prepared, pending, DownloadProgress(prepared.task.id, it, repository, speed, changed)) }
    }

    private fun run(prepared: PreparedDownload, pending: ArrayDeque<DownloadPart>,
        progress: DownloadProgress) {
        val parallelism = minOf(prepared.connections, pending.size)
        val pool = Executors.newFixedThreadPool(parallelism)
        val finished = ExecutorCompletionService<DownloadFailure?>(pool)
        val partTransfer = DownloadPartTransfer(repository, progress, networkAvailable)
        var parallel = parallelism
        var failedInARow = 0
        var succeededInARow = 0
        val active = mutableMapOf<Future<DownloadFailure?>, Attempt>()
        val retries = ArrayDeque<Work>()
        try {
            while (pending.isNotEmpty() || retries.isNotEmpty() || active.isNotEmpty()) {
                control.check()
                while (active.size < parallel && (retries.isNotEmpty() || pending.isNotEmpty())) {
                    val retry = retries.removeFirstOrNull()
                    val part = if (retry == null) pending.removeFirst() else
                        repository.parts(prepared.task.id).firstOrNull { it.index == retry.partIndex } ?: throw DownloadFailure(30)
                    val child = control.fork()
                    val future = finished.submit(Callable<DownloadFailure?> {
                        try {
                            if (retry != null) Thread.sleep(DownloadRetryPolicy.BACKOFF_MS)
                            partTransfer.run(prepared.task, part, child)
                            null
                        } catch (error: Exception) { DownloadFailure.from(error) }
                    })
                    active[future] = Attempt(retry ?: Work(part.index, 0), child)
                }
                val future = finished.take()
                val attempt = active.remove(future) ?: throw DownloadFailure(30)
                val failure = future.get()
                if (failure == null) {
                    failedInARow = 0
                    if (parallel < parallelism && ++succeededInARow >= parallel) {
                        parallel++
                        succeededInARow = 0
                    }
                    continue
                }
                control.check()
                val work = attempt.work.copy(failures = attempt.work.failures + 1)
                if (!failure.retryable || work.failures >= MAX_ATTEMPTS ||
                    ++failedInARow >= maxOf(2, parallelism * 2)) throw failure
                succeededInARow = 0
                if (failure.proxyGateway || failure.code == 503) parallel = maxOf(1, parallel - 1)
                retries.addLast(work)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw DownloadFailure(1, cause = error)
        } finally {
            active.values.forEach { it.control.abort() }
            // The next pass cannot use the destination until all interrupted writers have committed.
            var interrupted = Thread.interrupted()
            for (future in active.keys) {
                while (true) {
                    try { future.get(); break }
                    catch (_: InterruptedException) { interrupted = true }
                    catch (_: Exception) { break }
                }
            }
            pool.shutdownNow()
            try { progress.finish() } finally { if (interrupted) Thread.currentThread().interrupt() }
        }
    }

    companion object { private const val MAX_ATTEMPTS = 3 }
}
