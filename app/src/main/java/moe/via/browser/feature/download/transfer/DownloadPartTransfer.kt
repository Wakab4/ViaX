package moe.via.browser.feature.download.transfer

import java.io.IOException
import moe.via.browser.feature.download.http.DownloadHttp
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadTask

/** m5.d: one attempt changes only its own chunk; retry ownership belongs to the transfer group. */
internal class DownloadPartTransfer(private val repository: DownloadRepository, private val progress: DownloadProgress,
    private val networkAvailable: () -> Boolean) {
    fun run(task: DownloadTask, part: DownloadPart, control: DownloadControl) {
        var received = progress.received(part)
        if (part.length > 0 && received == part.length) return
        control.check()
        if (!networkAvailable()) throw DownloadFailure(32)
        val response = DownloadHttp(control).open(task, part, received)
        try {
            val expected = response.length
            if (part.length <= 0 && expected > 0) repository.partLength(task.id, part.index, part.start, expected)
            val buffer = ByteArray(64 * 1024)
            while (expected < 0 || received < expected) {
                control.check()
                val limit = if (expected < 0) buffer.size else minOf(buffer.size.toLong(), expected - received).toInt()
                val count = try { response.input.read(buffer, 0, limit) }
                catch (error: IOException) { throw DownloadFailure(20, cause = error) }
                if (count < 0) break
                progress.write(part, received, buffer, count)
                received += count
            }
            if (expected >= 0 && received != expected) throw DownloadFailure(31)
        } finally { runCatching { response.close() } }
    }
}
