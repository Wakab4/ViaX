package moe.via.browser.feature.download.http

import java.net.HttpURLConnection
import moe.via.browser.feature.download.model.DownloadPart
import moe.via.browser.feature.download.model.DownloadTask

/** m5.e.f and m5.d.e apply different headers for metadata negotiation and chunk IO. */
internal object NativeDownloadHeaders {
    fun probe(connection: HttpURLConnection, task: DownloadTask, referer: String?, userAgent: String?) {
        task.headers.forEach { (key, value) ->
            if (!key.equals("Referer", true) && !key.equals("User-Agent", true)) connection.addRequestProperty(key, value)
        }
        referer?.let { connection.setRequestProperty("Referer", it) }
        userAgent?.let { connection.setRequestProperty("User-Agent", it) }
    }
    fun part(connection: HttpURLConnection, task: DownloadTask, part: DownloadPart, received: Long) {
        task.headers.forEach { (key, value) ->
            if (!key.equals("ETag", true)) connection.setRequestProperty(key, value)
        }
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (part.length > 0 || received > 0) {
            val etag = task.etag?.takeIf { it.startsWith('"') }
            if (etag != null) connection.setRequestProperty("If-Match", etag)
            else task.lastModified?.let { connection.setRequestProperty("If-Unmodified-Since", it) }
            val end = part.end.takeIf { it >= 0 }?.toString().orEmpty()
            connection.setRequestProperty("Range", "bytes=${part.start + received}-$end")
        }
    }
}
