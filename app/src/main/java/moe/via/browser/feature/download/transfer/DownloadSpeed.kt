package moe.via.browser.feature.download.transfer

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/** The download rate is the sum of live segment rates, sampled from bytes written. */
internal class DownloadSpeed {
    private val rates = ConcurrentHashMap<Int, Long>()
    val bytesPerSecond get() = rates.values.sum()

    fun begin(index: Int, received: Long) = Meter(index, received)

    inner class Meter internal constructor(private val index: Int, received: Long) : AutoCloseable {
        private var sampledAt = SystemClock.elapsedRealtime()
        private var sampledBytes = received
        private var rate = 0L

        fun sample(received: Long, now: Long) {
            val elapsed = now - sampledAt
            if (elapsed <= 500L) return
            val next = (received - sampledBytes) * 1000L / elapsed
            rate = if (rate == 0L) next else (rate * 3 + next) / 4
            sampledAt = now
            sampledBytes = received
            rates[index] = rate
        }

        override fun close() { rates.remove(index) }
    }
}
