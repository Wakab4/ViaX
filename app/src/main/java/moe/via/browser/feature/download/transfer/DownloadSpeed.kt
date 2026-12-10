package moe.via.browser.feature.download.transfer

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

/** Measure bytes written by the whole task across range boundaries. */
internal class DownloadSpeed {
    private val written = AtomicLong()
    private var sampledAt = SystemClock.elapsedRealtime()
    private var sampledBytes = 0L
    private var rate = 0L

    fun record(count: Int) { written.addAndGet(count.toLong()) }

    val bytesPerSecond: Long
        @Synchronized get() {
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - sampledAt
            if (elapsed < 1000L) return rate
            val bytes = written.get()
            val next = (bytes - sampledBytes) * 1000L / elapsed
            rate = if (rate == 0L || next == 0L) next else (rate + next) / 2
            sampledAt = now
            sampledBytes = bytes
            return rate
        }
}
