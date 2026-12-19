package moe.via.browser.feature.download.transfer

import moe.via.browser.feature.download.model.DownloadMetadata
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadTask

internal data class PreparedDownload(val task: DownloadTask, val connections: Int, val parts: List<DownloadPart>)

/** m5.e.m/n/r: persisted chunks and destination length are prepared before each transfer pass. */
internal class DownloadTransferPlan(private val repository: DownloadRepository, private val sink: DownloadSink) {
    fun prepare(task: DownloadTask, metadata: DownloadMetadata, connections: Int, reuse: Boolean, fingerprint: DownloadTask = task): PreparedDownload {
        try {
            // Split-off chunks are appended with new indexes, so restore byte order before validating.
            val old = if (reuse) repository.parts(task.id).sortedBy { it.start }.mapIndexed { index, part -> part.copy(index = index) }
                else emptyList()
            val size = sink.size()
            val reusable = old.isNotEmpty() && fingerprint.total == metadata.total && fingerprint.etag == metadata.etag &&
                fingerprint.lastModified == metadata.lastModified && old.withIndex().all { (index, part) ->
                    part.start == (if (index == 0) 0L else old[index - 1].end + 1) &&
                        part.received >= 0 && (part.length > 0 && part.received <= part.length ||
                            part.end == -1L && index == 0 && old.size == 1) &&
                        (part.received == 0L || size >= part.start + part.received)
                } && (!metadata.ranges || old.last().end == metadata.total - 1)
            val parts = if (metadata.ranges && metadata.total > 0)
                partition(metadata.total, connections, if (reusable) old else listOf(DownloadPart(0, 0, metadata.total - 1)))
            else if (reusable) old else listOf(DownloadPart(0, 0, -1))
            if (!reusable) sink.prepareLength(if (metadata.ranges) metadata.total else 0)
            repository.prepare(task.id, metadata, parts, connections)
            return PreparedDownload(repository.get(task.id) ?: throw DownloadFailure(1), connections, parts)
        } catch (error: Exception) {
            if (error is DownloadFailure) throw error
            throw DownloadFailure(12, cause = error)
        }
    }
    private fun partition(total: Long, connections: Int, previous: List<DownloadPart>): List<DownloadPart> {
        if (connections == 1) return previous
        // Small ranges keep connections working when other ranges finish early.
        val length = minOf((total - 1) / connections + 1, maxOf(4L * 1024 * 1024, (total - 1) / 256 + 1))
        return buildList {
            for (part in previous) {
                if (part.complete || part.length - part.received <= length) {
                    add(part.copy(index = size))
                    continue
                }
                var start = part.start
                var received = part.received
                while (start <= part.end) {
                    val unread = minOf(length, part.end - start - received + 1)
                    val end = start + received + unread - 1
                    add(DownloadPart(size, start, end, received))
                    start = end + 1
                    received = 0
                }
            }
        }
    }
}
