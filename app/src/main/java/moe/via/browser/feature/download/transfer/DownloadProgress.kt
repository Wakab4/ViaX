package moe.via.browser.feature.download.transfer

import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadPart

/** One file sync makes the captured offsets durable before the database records them. */
internal class DownloadProgress(
    private val id: Long,
    private val output: SegmentOutput,
    private val repository: DownloadRepository,
    private val speed: DownloadSpeed,
    private val changed: (Long) -> Unit,
) {
    private val written = ConcurrentHashMap<Int, Long>()
    private val saved = mutableMapOf<Int, Long>()
    private val checkpoint = ReentrantLock()
    @Volatile private var savedAt = SystemClock.elapsedRealtime()

    fun received(part: DownloadPart): Long = written[part.index] ?: part.received

    fun write(part: DownloadPart, received: Long, buffer: ByteArray, count: Int) {
        try { output.writeAt(part.start + received, buffer, count) }
        catch (error: IOException) { throw DownloadFailure(12, cause = error) }
        written[part.index] = received + count
        speed.record(count)
        if (SystemClock.elapsedRealtime() - savedAt >= 1000L && checkpoint.tryLock()) {
            try { if (SystemClock.elapsedRealtime() - savedAt >= 1000L) save() }
            finally { checkpoint.unlock() }
        }
    }

    fun finish() = checkpoint.withLock { save() }

    private fun save() {
        val offsets = written.filter { (index, bytes) -> saved[index] != bytes }
        if (offsets.isEmpty()) return
        try {
            output.flush()
            repository.progress(id, offsets)
        } catch (error: Exception) { throw DownloadFailure(12, cause = error) }
        saved.putAll(offsets)
        savedAt = SystemClock.elapsedRealtime()
        changed(id)
    }
}
