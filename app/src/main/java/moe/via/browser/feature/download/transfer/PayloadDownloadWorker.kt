package moe.via.browser.feature.download.transfer

import android.os.SystemClock
import moe.via.browser.feature.download.data.DownloadPayloads
import moe.via.browser.feature.download.data.DownloadRepository
import moe.via.browser.feature.download.model.DownloadMetadata
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.model.DownloadState

internal class PayloadDownloadWorker(private val repository: DownloadRepository, private val payloads: DownloadPayloads,
    private val sink: DownloadSink, private val control: DownloadControl, private val speed: DownloadSpeed,
    private val changed: (Long) -> Unit) {
    fun run(id: Long, restart: Boolean = false): DownloadState {
        val task = repository.get(id) ?: return DownloadState.CANCELED
        try {
            control.check()
            val token = task.payload ?: throw DownloadFailure(DownloadFailure.PAYLOAD_MISSING)
            val payload = payloads.get(token) ?: throw DownloadFailure(DownloadFailure.PAYLOAD_EXPIRED)
            repository.state(id, DownloadState.RUNNING)
            val old = repository.parts(id).singleOrNull()
            var bytes = if (!restart && old != null && old.start == 0L && old.end == payload.size - 1 && old.received <= payload.size && sink.size() >= old.received) old.received else 0L
            if (bytes == 0L) sink.truncate(0)
            repository.prepare(id, DownloadMetadata(payload.size, false, null, null, payload.mime.substringBefore(';')), if (payload.size == 0L) emptyList() else listOf(DownloadPart(0, 0, payload.size - 1, bytes)))
            if (payload.size > bytes) {
                payloads.input(payload.token).use { input ->
                    var skipped = 0L
                    while (skipped < bytes) {
                        control.check()
                        val count = input.skip(bytes - skipped)
                        if (count > 0) skipped += count else {
                            if (input.read() < 0) throw DownloadFailure(DownloadFailure.PAYLOAD_INCOMPLETE)
                            skipped++
                        }
                    }
                    sink.open(bytes).use { output ->
                        val meter = speed.begin(0, bytes)
                        var checkpoint = bytes; var last = SystemClock.elapsedRealtime()
                        fun commit() { output.flush(); repository.progress(id, 0, bytes); checkpoint = bytes; last = SystemClock.elapsedRealtime(); changed(id) }
                        try {
                            val buffer = ByteArray(32 * 1024)
                            while (bytes < payload.size) {
                                control.check(); val count = input.read(buffer, 0, minOf(buffer.size.toLong(), payload.size - bytes).toInt())
                                if (count < 0) throw DownloadFailure(DownloadFailure.PAYLOAD_INCOMPLETE)
                                output.write(buffer, count); bytes += count
                                val now = SystemClock.elapsedRealtime()
                                meter.sample(bytes, now)
                                if (now - last >= 250L) commit()
                            }
                        } finally {
                            try { if (checkpoint != bytes) commit() } finally { meter.close() }
                        }
                    }
                }
            }
            control.check(); repository.complete(id); changed(id); return DownloadState.COMPLETE
        } catch (error: Exception) {
            val state = control.requestedState ?: DownloadState.FAILED
            repository.state(id, state, if (state == DownloadState.FAILED) error.message else null); changed(id); return state
        }
    }
}
