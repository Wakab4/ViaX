package moe.via.browser.feature.download.transfer

import android.content.Context
import androidx.annotation.StringRes
import moe.via.browser.R
import java.io.IOException
import java.io.InterruptedIOException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import java.util.concurrent.RejectedExecutionException

/** m5.h: error identity drives retries; its canonical message is what Native persists in tasks. */
internal class DownloadFailure(val code: Int, message: String? = name(code), cause: Throwable? = null,
    val proxyGateway: Boolean = false) : IOException(message, cause) {
    val retryable get() = proxyGateway || code == 20 || code == 23 || code == 31 || code == 500 || code == 503

    companion object {
        const val PAYLOAD_MISSING = 41
        const val PAYLOAD_EXPIRED = 42
        const val PAYLOAD_INCOMPLETE = 43

        private data class Reason(val message: String, @param:StringRes val resource: Int)
        private val reasons = mapOf(
            1 to Reason("User Cancel", R.string.ui_download_reason_cancelled),
            2 to Reason("Unsupported Protocol", R.string.ui_download_reason_protocol),
            11 to Reason("Can Not Create File", R.string.ui_download_create_error),
            12 to Reason("Can Not Write File", R.string.ui_download_reason_write),
            20 to Reason("Http Data Error", R.string.ui_download_reason_http_data),
            21 to Reason("Http Bad Request", R.string.ui_download_reason_address),
            22 to Reason("Certificate Error", R.string.ui_download_reason_certificate),
            23 to Reason("Network Timeout", R.string.ui_download_reason_timeout),
            24 to Reason("Non Resumable", R.string.ui_download_reason_resume),
            25 to Reason("Too Many Redirects", R.string.ui_download_reason_redirect),
            30 to Reason("Task Submit Failed", R.string.ui_download_reason_submit),
            31 to Reason("Chunk Verify Failed", R.string.ui_download_reason_chunk),
            32 to Reason("No Network Connection", R.string.ui_download_reason_connection),
            40 to Reason("Decode Error", R.string.ui_download_reason_decode),
            PAYLOAD_MISSING to Reason("Missing download payload", R.string.ui_download_payload_missing),
            PAYLOAD_EXPIRED to Reason("Download payload expired", R.string.ui_download_payload_expired),
            PAYLOAD_INCOMPLETE to Reason("Incomplete download payload", R.string.ui_download_payload_incomplete),
        )
        private val labels = reasons.values.associate { it.message to it.resource }
        private val httpStatus = Regex("""HTTP Error: ([0-9]{3})(?: (.*))?""")

        fun label(context: Context, message: String?): String {
            if (message.isNullOrEmpty()) return context.getString(R.string.ref_download_ui_failed)
            val status = httpStatus.matchEntire(message)
            val detail = if (status == null) labels[message]?.let(context::getString) ?: message else {
                val label = context.getString(R.string.ui_download_reason_http_status, status.groupValues[1])
                val reason = status.groups[2]?.value?.takeUnless { it.isBlank() || it == "null" }
                if (reason == null) label else "$label ($reason)"
            }
            return context.getString(R.string.ref_download_ui_failed_detail, detail)
        }

        fun http(code: Int, reason: String?, usingProxy: Boolean = false) =
            DownloadFailure(code, "HTTP Error: $code $reason", proxyGateway = usingProxy && (code == 502 || code == 504))
        fun from(error: Exception): DownloadFailure = when (error) {
            is DownloadFailure -> error
            is SocketTimeoutException -> DownloadFailure(23, cause = error)
            is TransferStopped, is InterruptedIOException, is InterruptedException -> DownloadFailure(1, cause = error)
            is MalformedURLException, is UnknownHostException -> DownloadFailure(21, cause = error)
            is GeneralSecurityException -> DownloadFailure(22, cause = error)
            is RejectedExecutionException -> DownloadFailure(30, cause = error)
            else -> DownloadFailure(20, cause = error)
        }
        private fun name(code: Int): String? = reasons[code]?.message
    }
}
