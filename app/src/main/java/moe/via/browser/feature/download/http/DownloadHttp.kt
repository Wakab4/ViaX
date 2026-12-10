package moe.via.browser.feature.download.http

import android.webkit.CookieManager
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import moe.via.browser.feature.download.transfer.DownloadFailure
import moe.via.browser.feature.download.model.DownloadHead
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.model.DownloadTask
import moe.via.browser.feature.download.transfer.DownloadControl
import moe.via.browser.feature.proxy.BrowserProxy

/** Confirmation HEAD and task GET retain their distinct Native owners and connection policies. */
internal class DownloadHttp(private val control: DownloadControl) {
    fun head(url: String, headers: Map<String, String>): DownloadHead? {
        val connection = BrowserProxy.openDownload(URL(url))
        control.attach(connection)
        try {
            connection.requestMethod = "HEAD"
            CookieManager.getInstance().getCookie(url)?.let { connection.setRequestProperty("Cookie", it) }
            connection.setRequestProperty("Referer", url)
            headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { connection.setRequestProperty("User-Agent", it.value) }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            return DownloadHead(connection.contentLengthLong, connection.contentType?.substringBefore(';')?.trim(), connection.getHeaderField("Content-Disposition"))
        } finally { control.detach(connection) }
    }
    fun open(task: DownloadTask, part: DownloadPart, received: Long): Response {
        val connection = NativeDownloadConnection(control).open(task.url, { NativeDownloadHeaders.part(it, task, part, received) })
        try {
            val code = connection.responseCode
            if (code != 200 && code != 206) throw DownloadFailure.http(code, connection.responseMessage, connection.usingProxy())
            val length = connection.getHeaderField("Content-Length")?.toLongOrNull()
            val expected = if (code == 206) {
                val range = DownloadContentRange.parse(connection.getHeaderField("Content-Range")) ?: throw DownloadFailure(24)
                if (range.start != part.start + received ||
                    (part.end >= 0 && range.end != part.end) ||
                    (part.end < 0 && range.end != range.total - 1) ||
                    (task.total > 0 && range.total > 0 && range.total != task.total) ||
                    (length != null && length != range.end - range.start + 1)) throw DownloadFailure(24)
                val responseTag = connection.getHeaderField("ETag")
                val modified = connection.getHeaderField("Last-Modified")
                if (task.etag != null && responseTag != null && responseTag != task.etag ||
                    task.etag == null && task.lastModified != null && modified != null && modified != task.lastModified) throw DownloadFailure(24)
                range.end - part.start + 1
            } else {
                if (received > 0 || part.start > 0 || part.length in 1 until task.total ||
                    (part.length > 0 && length != null && length != part.length)) throw DownloadFailure(24)
                if (part.length > 0) part.length else length ?: -1
            }
            return Response(connection, connection.inputStream, expected)
        } catch (error: Exception) { control.detach(connection); throw error }
    }
    inner class Response(private val connection: HttpURLConnection, val input: InputStream, val length: Long) : Closeable {
        override fun close() {
            try { input.close() }
            catch (error: IOException) { connection.disconnect(); throw error }
            finally { control.release(connection) }
        }
    }
}

internal data class DownloadContentRange(val start: Long, val end: Long, val total: Long) {
    companion object {
        private val pattern = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        fun parse(value: String?): DownloadContentRange? {
            val match = value?.let(pattern::matchEntire) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].let { if (it == "*") -1L else it.toLongOrNull() ?: return null }
            return DownloadContentRange(start, end, total).takeIf {
                end in start until Long.MAX_VALUE && (total == -1L || end < total)
            }
        }
    }
}
