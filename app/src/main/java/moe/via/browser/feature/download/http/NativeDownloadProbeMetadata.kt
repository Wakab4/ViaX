package moe.via.browser.feature.download.http

import moe.via.browser.core.mime.NativeMimeTypes

import java.net.HttpURLConnection
import java.util.Locale
import moe.via.browser.feature.download.model.DownloadMetadata
import moe.via.browser.feature.download.model.DownloadTask

internal data class AcceptedDownloadProbe(val metadata: DownloadMetadata, val name: String, val mime: String)

/** m5.e.q: HTML matching precedes metadata acceptance and the optional flags4 rename. */
internal object NativeDownloadProbeMetadata {
    fun accept(connection: HttpURLConnection, task: DownloadTask): AcceptedDownloadProbe? {
        var mime = connection.contentType
        val separator = mime?.indexOf(';') ?: -1
        if (separator > 0) mime = mime?.substring(0, separator)?.trim { it <= ' ' }?.lowercase(Locale.ROOT)
        var extension = NativeMimeTypes.extension(mime)
        if (mime == null || mime == "application/octet-stream") {
            val guessed = NativeDownloadFilename.guess(connection.url.toString(), connection.getHeaderField("Content-Disposition"), null)
            val dot = guessed.lastIndexOf('.')
            if (dot >= 0) {
                extension = guessed.substring(dot + 1)
                mime = NativeMimeTypes.mime(extension, mime)
            }
        }
        val html = mime == "text/html" || extension == "html" || extension == "htm"
        if (html != (task.mime == "text/html")) return null
        var name = task.name
        var acceptedMime = task.mime
        if (task.allowMimeChange && mime != null && !mime.equals(task.mime, true)) {
            if (!extension.isNullOrEmpty() && extension != "bin") {
                val dot = name.lastIndexOf('.')
                name = if (dot >= 0) name.substring(0, dot + 1) + extension else "$name.$extension"
            }
            acceptedMime = mime
        }
        val contentRange = DownloadContentRange.parse(connection.getHeaderField("Content-Range"))
        var length = contentRange?.total ?: connection.contentLengthLong
        val ranged = !html && length > 0 && ("bytes".equals(connection.getHeaderField("Accept-Ranges"), true) || contentRange != null)
        if (html) length = -1
        val etag = connection.getHeaderField("ETag")?.takeIf(String::isNotEmpty)
        val modified = connection.getHeaderField("Last-Modified")?.takeIf(String::isNotEmpty)
        return AcceptedDownloadProbe(DownloadMetadata(length, ranged, etag, modified, acceptedMime), name, acceptedMime)
    }
}
