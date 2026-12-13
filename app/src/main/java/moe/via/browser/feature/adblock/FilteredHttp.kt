package moe.via.browser.feature.adblock

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import androidx.webkit.WebResourceResponseCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import moe.via.browser.feature.adblock.rules.HttpFilterPlan
import moe.via.browser.feature.adblock.rules.HttpModifier.Kind
import moe.via.browser.feature.adblock.rules.NetworkRule
import moe.via.browser.feature.adblock.rules.TextReplacement
import moe.via.browser.feature.proxy.BrowserProxy
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.concurrent.TimeUnit

data class AdblockResult(val response: WebResourceResponse, val blocked: Boolean)

/** Only fetch resources selected by an HTTP modifier. WebView owns cookie policy and redirects. */
internal object FilteredHttp {
    private val cookieIntercept by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.COOKIE_INTERCEPT) }
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .readTimeout(30, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                // Apply removals after OkHttp adds its defaults, including User-Agent.
                val request = chain.request()
                val remove = request.tag(HttpFilterPlan::class.java)?.removeFromRequest.orEmpty()
                val filtered = if (remove.isEmpty()) request else request.newBuilder().apply {
                    remove.forEach(::removeHeader)
                }.build()
                chain.proceed(filtered)
            }
            .build()
    }
    private val hopHeaders = setOf("connection", "proxy-connection", "keep-alive", "transfer-encoding",
        "proxy-authorization", "proxy-authenticate", "te", "trailer", "upgrade")

    fun configure(settings: WebSettings) {
        if (cookieIntercept) WebSettingsCompat.setCookiesIncludedInShouldInterceptRequest(settings, true)
    }

    fun accepts(request: WebResourceRequest): Boolean {
        if (!cookieIntercept || request.method != "GET" && request.method != "HEAD") return false
        return request.requestHeaders.keys.none {
            it.equals("Range", true) || it.equals("Upgrade", true) || it.equals("Content-Length", true)
        }
    }

    fun load(request: WebResourceRequest, plan: HttpFilterPlan, block: (NetworkRule) -> AdblockResult): AdblockResult? {
        val url = request.url.toString().toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val outgoing = Request.Builder().url(url).method(request.method, null).tag(HttpFilterPlan::class.java, plan)
        return try {
            for ((name, value) in request.requestHeaders) {
                val key = name.lowercase()
                if (key in hopHeaders || key == "host" || key == "accept-encoding") continue
                if (key == "cookie") plan.requestCookie(value)?.let { outgoing.header(name, it) }
                else outgoing.header(name, value)
            }
            val proxy = BrowserProxy.webProxy()
            val route = if (proxy == null) client else client.newBuilder().proxy(proxy).build()
            val response = route.newCall(outgoing.build()).execute()
            convert(response, plan, block)
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun convert(response: Response, plan: HttpFilterPlan, block: (NetworkRule) -> AdblockResult): AdblockResult? {
        var streaming = false
        try {
            val rules = plan.response(response.headers)
            rules.firstOrNull { it.http?.kind == Kind.HEADER }?.let { return block(it) }
            // WebResourceResponse cannot represent redirects. Use the standard block page
            // for a suppressed navigation so a new tab still offers "Continue loading".
            if (response.isRedirect && response.header("Location") != null) {
                rules.firstOrNull { it.http?.kind == Kind.REMOVE_HEADER && it.http.value == "location" }?.let { return block(it) }
            }
            if (response.code in 300..399 || response.code == 401 || response.code == 407 || response.code !in 200..599) return null
            if (response.header("Content-Disposition")?.startsWith("attachment", true) == true) return null
            if (response.header("Content-Encoding")?.equals("identity", true) == false) return null

            val headers = response.headers.newBuilder()
            for (rule in rules) {
                val modifier = rule.http ?: continue
                when (modifier.kind) {
                    Kind.REMOVE_HEADER -> if (!modifier.value.startsWith("request:")) headers.removeAll(modifier.value)
                    Kind.CSP -> headers.add("Content-Security-Policy", modifier.value)
                    else -> Unit
                }
            }

            val type = response.body.contentType()
            val mime = if (type != null) type.type + "/" + type.subtype else "application/octet-stream"
            val empty = response.request.method == "HEAD" || response.code == 204 || response.code == 205
            val changed = if (empty || type == null) null else replaceBody(response, type, plan.replacements)
            if (changed != null) {
                headers.set("Content-Length", changed.size.toString())
                headers.removeAll("ETag").removeAll("Content-MD5").removeAll("Digest").removeAll("Content-Digest")
            }
            val fields = headers.build()
            val reason = response.message.takeIf { it.isNotBlank() && it.all { c -> c in ' '..'~' } } ?: "HTTP " + response.code
            val data = when {
                empty -> null
                changed != null -> changed.inputStream()
                else -> response.body.byteStream()
            }
            val result = WebResourceResponseCompat(mime, type?.charset()?.name(), response.code, reason, responseHeaders(fields), data)
            result.setCookies(fields.values("Set-Cookie").mapNotNull(plan::responseCookie))
            val webResponse = result.toWebResourceResponse()
            streaming = !empty && changed == null
            return AdblockResult(webResponse, blocked = false)
        } finally {
            // WebView closes the stream of a returned response. Every other path releases it here.
            if (!streaming) response.close()
        }
    }

    private fun responseHeaders(fields: Headers): Map<String, String> = buildMap {
        for (name in fields.names()) {
            if (name.equals("Set-Cookie", true) || name.lowercase() in hopHeaders) continue
            put(name, fields.values(name).joinToString(", "))
        }
    }

    private fun replaceBody(response: Response, type: MediaType, replacements: List<TextReplacement>): ByteArray? {
        if (replacements.isEmpty() || response.code == 206 || response.header("Content-Range") != null) return null
        if (type.subtype == "event-stream" || type.type != "text" && type.subtype !in textTypes &&
            !type.subtype.endsWith("+json") && !type.subtype.endsWith("+xml")) return null
        val limit = TextReplacement.LIMIT
        if (response.body.contentLength() > limit) return null
        // Peeking keeps the original stream intact for oversized, malformed or unchanged text.
        val bytes = response.peekBody(limit + 1L).bytes()
        if (bytes.size > limit) return null
        val charset = type.charset(Charsets.UTF_8) ?: return null
        return try {
            val original = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            val result = replacements.fold(original) { text, rule -> rule.apply(text) }
            if (result == original || !charset.newEncoder().canEncode(result)) return null
            result.toByteArray(charset).takeIf { it.size <= limit }
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private val textTypes = setOf("json", "xml", "javascript", "ecmascript", "x-javascript",
        "x-www-form-urlencoded", "vnd.apple.mpegurl", "x-mpegurl")
}
