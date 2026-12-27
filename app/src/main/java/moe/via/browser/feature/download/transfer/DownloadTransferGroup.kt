package moe.via.browser.feature.download.transfer

import android.os.SystemClock
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import moe.via.browser.core.logging.NativeLog
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadPart

/** Keep the available connections busy and recover parallelism after a transient failure. */
internal class DownloadTransferGroup(private val repository: DownloadRepository, private val sink: DownloadSink,
    private val control: DownloadControl, private val networkAvailable: () -> Boolean,
    private val speed: DownloadSpeed, private val changed: (Long) -> Unit) {
    private data class Work(val partIndex: Int, val failures: Int, val replaced: Boolean = false)
    private class Attempt(val work: Work, val control: DownloadControl, val part: DownloadPart, val limit: PartLimit,
        val startedAt: Long, val startReceived: Long) {
        var sampledAt = startedAt
        var sampledBytes = startReceived
        var replacing = false
    }

    fun run(prepared: PreparedDownload) {
        val pending = ArrayDeque(prepared.parts.filterNot { it.complete })
        if (pending.isEmpty()) return
        val output = try { sink.open(0) } catch (error: Exception) { throw DownloadFailure(12, cause = error) }
        output.use { run(prepared, pending, DownloadProgress(prepared.task.id, it, repository, speed, changed)) }
    }

    private fun run(prepared: PreparedDownload, pending: ArrayDeque<DownloadPart>,
        progress: DownloadProgress) {
        // Use every connection even when few chunks remain; idle ones take over the tail of slow chunks.
        val parallelism = prepared.connections
        val pool = Executors.newFixedThreadPool(parallelism)
        val finished = ExecutorCompletionService<DownloadFailure?>(pool)
        val partTransfer = DownloadPartTransfer(repository, progress, networkAvailable)
        var nextIndex = prepared.parts.maxOf { it.index } + 1
        var parallel = parallelism
        var failedInARow = 0
        var succeededInARow = 0
        val active = mutableMapOf<Future<DownloadFailure?>, Attempt>()
        val retries = ArrayDeque<Work>()
        var peerRate = 0L
        var peerAt = 0L
        var nextReplacement = 0L
        var replacementsLeft = parallelism

        fun submit(work: Work, part: DownloadPart, retry: Boolean) {
            val child = control.fork()
            val limit = PartLimit(part.end)
            val attempt = Attempt(work, child, part, limit, SystemClock.elapsedRealtime(), progress.received(part))
            val future = finished.submit(Callable<DownloadFailure?> {
                try {
                    if (retry) Thread.sleep(DownloadRetryPolicy.BACKOFF_MS)
                    partTransfer.run(prepared.task, part, child, limit)
                    null
                } catch (error: Exception) { DownloadFailure.from(error) }
            })
            active[future] = attempt
        }

        // An open socket can trickle indefinitely, even below the minimum size for splitting.
        // Only replace a proven outlier when a recent peer on this download finished much faster.
        fun replaceStraggler() {
            val now = SystemClock.elapsedRealtime()
            if (parallel < 2 || replacementsLeft == 0 || now < nextReplacement ||
                peerRate == 0L || now - peerAt > PEER_MAX_AGE_MS) return
            for (attempt in active.values) {
                if (attempt.replacing || attempt.work.replaced || attempt.limit.end < 0) continue
                val elapsed = now - attempt.sampledAt
                if (elapsed < SLOW_SAMPLE_MS) continue
                val received = progress.received(attempt.part)
                val rate = (received - attempt.sampledBytes) * 1000 / elapsed
                attempt.sampledAt = now
                attempt.sampledBytes = received
                val remaining = attempt.limit.end - attempt.part.start - received + 1
                if (received == attempt.startReceived || rate >= peerRate / 4 ||
                    remaining < MIN_RESTART_BYTES || remaining <= rate * SLOW_SAMPLE_MS / 1000) continue
                attempt.replacing = true
                replacementsLeft--
                nextReplacement = now + SLOW_SAMPLE_MS
                attempt.control.abort()
                NativeLog.debug("DownloadTransfer", "Replacing slow range: $rate B/s, peer $peerRate B/s")
                return
            }
        }

        // Hand the second half of the chunk expected to finish last to an idle connection.
        fun split(): DownloadPart? {
            val now = SystemClock.elapsedRealtime()
            val candidate = active.values.mapNotNull { attempt ->
                if (attempt.replacing || attempt.limit.end < 0) return@mapNotNull null
                val elapsed = now - attempt.startedAt
                if (elapsed < MIN_SAMPLE_MS) return@mapNotNull null
                val received = progress.received(attempt.part)
                val remaining = attempt.limit.end - attempt.part.start - received + 1
                if (remaining < 2 * MIN_SPLIT) return@mapNotNull null
                val rate = (received - attempt.startReceived) * 1000 / elapsed
                val remainingMs = if (rate <= 0) Long.MAX_VALUE else remaining * 1000 / rate
                if (remainingMs < MIN_REMAINING_MS) null else attempt to remainingMs
            }.maxByOrNull { it.second }?.first ?: return null
            synchronized(candidate.limit) {
                val end = candidate.limit.end
                val position = candidate.part.start + progress.received(candidate.part)
                val remaining = end - position + 1
                if (remaining < 2 * MIN_SPLIT) return null
                val start = position + remaining / 2
                repository.splitPart(prepared.task.id, candidate.part.index, start - 1, nextIndex, end)
                candidate.limit.end = start - 1
                return DownloadPart(nextIndex++, start, end)
            }
        }

        try {
            while (pending.isNotEmpty() || retries.isNotEmpty() || active.isNotEmpty()) {
                control.check()
                while (active.size < parallel && (retries.isNotEmpty() || pending.isNotEmpty())) {
                    val retry = retries.removeFirstOrNull()
                    val part = if (retry == null) pending.removeFirst() else
                        repository.parts(prepared.task.id).firstOrNull { it.index == retry.partIndex } ?: throw DownloadFailure(30)
                    submit(retry ?: Work(part.index, 0), part, retry != null)
                }
                // Keep all connections streaming while queued ranges can still occupy the pool.
                if (active.size < parallel) replaceStraggler()
                while (active.size < parallel) {
                    val part = split() ?: break
                    submit(Work(part.index, 0), part, retry = false)
                }
                // With idle connections, look again shortly for a chunk worth splitting.
                val future = if (active.size < parallel) finished.poll(SPLIT_POLL_MS, TimeUnit.MILLISECONDS) ?: continue
                    else finished.take()
                val attempt = active.remove(future) ?: throw DownloadFailure(30)
                val failure = future.get()
                // The old writer is done. Retry with its latest split boundary and in-memory offset.
                if (attempt.replacing && failure != null && (failure.code == 1 || failure.retryable)) {
                    control.check()
                    retries.addFirst(attempt.work.copy(replaced = true))
                    continue
                }
                if (failure == null) {
                    if (pending.isEmpty() && !attempt.replacing) {
                        val now = SystemClock.elapsedRealtime()
                        val bytes = progress.received(attempt.part) - attempt.startReceived
                        if (bytes >= MIN_SPLIT) {
                            val rate = bytes * 1000 / maxOf(1L, now - attempt.startedAt)
                            peerRate = if (now - peerAt > PEER_MAX_AGE_MS || peerRate == 0L) rate else (peerRate + rate) / 2
                            peerAt = now
                        }
                    }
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

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val SLOW_SAMPLE_MS = 4_000L
        private const val PEER_MAX_AGE_MS = 8_000L
        private const val MIN_RESTART_BYTES = 64L * 1024
        private const val MIN_SPLIT = 512L * 1024
        private const val MIN_SAMPLE_MS = 1_500L
        private const val MIN_REMAINING_MS = 2_000L
        private const val SPLIT_POLL_MS = 500L
    }
}
