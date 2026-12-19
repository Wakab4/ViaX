package moe.via.browser.feature.download.transfer

import java.io.IOException
import moe.via.browser.feature.download.http.DownloadHttp
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadTask

/**
 * Last byte a running chunk may write. The transfer group only lowers it, under this object's lock, when it hands
 * the tail of a slow chunk to an idle connection. A negative value means the chunk has no known end.
 */
internal class PartLimit(@Volatile var end: Long)

/** m5.d: one attempt changes only its own chunk; retry ownership belongs to the transfer group. */
internal class DownloadPartTransfer(private val repository: DownloadRepository, private val progress: DownloadProgress,
    private val networkAvailable: () -> Boolean) {
    fun run(task: DownloadTask, part: DownloadPart, control: DownloadControl, limit: PartLimit = PartLimit(part.end)) {
        var received = progress.received(part)
        if (part.length > 0 && received >= limit.end - part.start + 1) return
        control.check()
        if (!networkAvailable()) throw DownloadFailure(32)
        val response = DownloadHttp(control).open(task, part, received)
        try {
            val expected = response.length
            if (part.length <= 0 && expected > 0) repository.partLength(task.id, part.index, part.start, expected)
            fun target() = if (expected < 0 || limit.end < 0) expected else minOf(expected, limit.end - part.start + 1)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                control.check()
                val bound = target()
                if (bound >= 0 && received >= bound) break
                val size = if (bound < 0) buffer.size else minOf(buffer.size.toLong(), bound - received).toInt()
                val count = try { response.input.read(buffer, 0, size) }
                catch (error: IOException) { throw DownloadFailure(20, cause = error) }
                if (count < 0) break
                // The limit may have been lowered while reading; bytes past it belong to the split-off chunk.
                val accepted = synchronized(limit) {
                    val allowed = target().let { if (it < 0) count else minOf(count.toLong(), it - received).toInt() }
                    if (allowed > 0) progress.write(part, received, buffer, allowed)
                    allowed
                }
                if (accepted <= 0) break
                received += accepted
            }
            val bound = target()
            if (bound >= 0 && received != bound) throw DownloadFailure(31)
        } finally { runCatching { response.close() } }
    }
}
