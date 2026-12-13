package moe.via.browser.feature.adblock

import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import java.util.Locale

object FilterRequestTypes {
    const val FRAME = 256
    const val DOCUMENT = 512

    fun of(request: WebResourceRequest): Int {
        if (request.isForMainFrame) return DOCUMENT
        if (request.url.scheme in setOf("ws", "wss")) return 8192
        val headers = request.requestHeaders
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        if (header("X-Requested-With").equals("XMLHttpRequest", true)) return 16384
        when (header("Sec-Fetch-Dest")?.lowercase(Locale.ROOT)) {
            "script", "worker", "sharedworker", "serviceworker" -> return 32
            "style" -> return 128
            "image" -> return 64
            "audio", "video", "track" -> return 1024
            "font" -> return 2048
            "iframe", "frame" -> return FRAME
            "object", "embed" -> return moe.via.browser.feature.adblock.rules.NetworkRule.OBJECT
            "empty" -> return 16384
        }
        val extension = request.url.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        return fromExtension(extension) ?: mime(header("Accept").orEmpty().substringBefore(',').substringBefore(';').trim())
    }
    private fun fromExtension(extension: String): Int? {
        when (extension) {
            "js", "mjs" -> return 32
            "css" -> return 128
            "otf", "ttf", "ttc", "woff", "woff2" -> return 2048
        }
        if (extension != "php") {
            val mime = when (extension) { "json" -> "application/json"; "mht", "mhtml" -> "multipart/related"; else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) }
            if (!mime.isNullOrEmpty() && mime != "application/octet-stream") return mime(mime)
        }
        return null
    }
    private fun mime(value: String): Int = when {
        value in setOf("application/javascript", "application/x-javascript", "text/javascript") -> 32
        value == "text/css" -> 128
        value == "text/html" || value == "application/xhtml+xml" -> FRAME
        value.startsWith("image/") -> 64
        value.startsWith("video/") || value.startsWith("audio/") -> 1024
        value.startsWith("font/") -> 2048
        else -> 16
    }
}
