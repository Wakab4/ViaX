package moe.via.browser.feature.adblock

import android.content.Context
import android.webkit.WebResourceResponse
import org.json.JSONObject

/** All replacements are local responses. A subscription cannot name a file or external URL. */
internal object AdblockRedirects {
    private val scripts = setOf("google-ima3", "google-ima3-dai", "googlesyndication-adsbygoogle",
        "googletagservices-gpt", "amazon-apstag", "prebid-ads", "google-analytics", "gemius", "prevent-fab-3.2.0")
    private val media = mapOf("1x1-transparent.gif" to ("image/gif" to "1x1-transparent.gif"),
        "2x2-transparent.png" to ("image/png" to "2x2-transparent.png"), "32x32-transparent.png" to ("image/png" to "32x32-transparent.png"),
        "noopmp3-0.1s" to ("audio/mpeg" to "noopmp3-0.1s.mp3"), "noopmp4-1s" to ("video/mp4" to "noopmp4-1s.mp4"))
    private val empty = mapOf("noopjs" to ("application/javascript" to ""), "nooptext" to ("text/plain" to ""),
        "noopframe" to ("text/html" to "<!doctype html><title></title>"), "noopjson" to ("application/json" to "{}"),
        "noopcss" to ("text/css" to ""))
    private val aliases = mapOf("blank-js" to "noopjs", "blank-text" to "nooptext", "blank-html" to "noopframe",
        "1x1-transparent-gif" to "1x1-transparent.gif", "2x2-transparent-png" to "2x2-transparent.png",
        "32x32-transparent-png" to "32x32-transparent.png", "noop.js" to "noopjs", "noop.html" to "noopframe")
    @Volatile private var serviceCode: String? = null
    private fun name(argument: String) = argument.substringBefore(':').let { aliases[it] ?: it }
    fun supported(argument: String): Boolean {
        val n = name(argument)
        return n in scripts || n in media || n in empty || n in setOf("noopvast-2.0","noopvast-3.0","noopvast-4.0","noopvmap-1.0")
    }
    fun response(context: Context, argument: String, range: String?): WebResourceResponse? {
        if (!supported(argument)) return null
        val n = name(argument)
        media[n]?.let { (mime, file) ->
            val bytes = context.assets.open("adblock/redirects/$file").use { it.readBytes() }
            val limits = range?.let { Regex("""bytes=(\d*)-(\d*)""").matchEntire(it.trim()) }
            if (limits == null || limits.groupValues.drop(1).all(String::isEmpty))
                return WebResourceResponse(mime, null, 200, "OK", mapOf("Accept-Ranges" to "bytes",
                    "Content-Length" to bytes.size.toString()), bytes.inputStream())
            val left = limits.groupValues[1].toLongOrNull()
            val right = limits.groupValues[2].toLongOrNull()
            val start = left ?: (bytes.size - (right ?: 0L)).coerceAtLeast(0)
            val end = if (left == null || right == null) bytes.lastIndex.toLong() else minOf(right, bytes.lastIndex.toLong())
            if (start !in 0..end) return WebResourceResponse(mime, null, 416, "Range Not Satisfiable",
                mapOf("Content-Range" to "bytes */" + bytes.size), byteArrayOf().inputStream())
            val count = (end - start + 1).toInt()
            return WebResourceResponse(mime, null, 206, "Partial Content", mapOf("Accept-Ranges" to "bytes",
                "Content-Length" to count.toString(), "Content-Range" to "bytes $start-$end/" + bytes.size),
                bytes.inputStream(start.toInt(), count))
        }
        val (mime, body) = empty[n] ?: when {
            n in scripts -> {
                val source = serviceCode ?: context.assets.open("adblock/service-filters.js").bufferedReader().use { it.readText() }
                    .trimEnd().removeSuffix(";").also { serviceCode = it }
                "application/javascript" to (source + "({add:function(n,run){if(n===" + JSONObject.quote(n) + ")run();}});")
            }
            n.startsWith("noopvast-") -> "application/xml" to ("<?xml version=\"1.0\"?><VAST version=\"" + n.substringAfter('-') + "\"></VAST>")
            else -> "application/xml" to "<?xml version=\"1.0\"?><vmap:VMAP xmlns:vmap=\"http://www.iab.net/videosuite/vmap\" version=\"1.0\"></vmap:VMAP>"
        }
        return WebResourceResponse(mime, "UTF-8", body.byteInputStream())
    }
}
