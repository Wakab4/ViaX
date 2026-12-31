package moe.via.browser.feature.site.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One cookie as it can be written back through CookieManager.setCookie. */
internal data class CookieDraft(
    val name: String,
    val value: String,
    /** Request host used to build the URL passed to CookieManager. */
    val host: String,
    /** True writes a Domain attribute so the cookie also applies to subdomains. */
    val domainWide: Boolean,
    val path: String = "/",
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
    /** -1 unspecified, 0 none, 1 lax, 2 strict. */
    val sameSite: Int = -1,
    /** Unix milliseconds, or null for a session cookie. */
    val expiresAt: Long? = null,
) {
    val url: String get() = "${if (secure) "https" else "http"}://$host${path.ifEmpty { "/" }}"
}

internal object SiteCookieCodec {
    /** Chromium caps persistent cookies at 400 days. */
    const val IMPORT_LIFETIME_MS = 400L * 24 * 60 * 60 * 1000

    fun setCookieHeader(draft: CookieDraft): String = buildString {
        append(draft.name).append('=').append(draft.value)
        if (draft.domainWide) append("; Domain=.").append(draft.host.trimStart('.'))
        append("; Path=").append(draft.path.ifEmpty { "/" })
        draft.expiresAt?.let { append("; Expires=").append(httpDate(it)) }
        // SameSite=None is rejected unless the cookie is also Secure.
        val secure = draft.secure || draft.sameSite == 0
        if (secure) append("; Secure")
        if (draft.httpOnly) append("; HttpOnly")
        when (draft.sameSite) {
            0 -> append("; SameSite=None")
            1 -> append("; SameSite=Lax")
            2 -> append("; SameSite=Strict")
        }
    }

    fun requestHeader(cookies: List<CookieDraft>): String =
        cookies.joinToString("; ") { "${it.name}=${it.value}" }

    fun json(cookies: List<CookieDraft>): String = JSONArray().apply {
        cookies.forEach { cookie ->
            put(JSONObject().apply {
                put("name", cookie.name)
                put("value", cookie.value)
                put("domain", if (cookie.domainWide) ".${cookie.host}" else cookie.host)
                put("hostOnly", !cookie.domainWide)
                put("path", cookie.path)
                put("secure", cookie.secure)
                put("httpOnly", cookie.httpOnly)
                put("sameSite", when (cookie.sameSite) { 0 -> "no_restriction"; 1 -> "lax"; 2 -> "strict"; else -> "unspecified" })
                put("session", cookie.expiresAt == null)
                cookie.expiresAt?.let { put("expirationDate", it / 1000.0) }
            })
        }
    }.toString(2)

    /**
     * Accepts a Cookie request header ("a=1; b=2", optionally prefixed with "Cookie:" and spread
     * over several lines) or a JSON array exported by common cookie editor extensions.
     */
    fun parse(text: String, host: String, domainWide: Boolean, now: Long = System.currentTimeMillis()): List<CookieDraft> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) parseJson(trimmed, host, now)?.let { return it }
        val expires = now + IMPORT_LIFETIME_MS
        return trimmed.lineSequence()
            .map { it.trim().removePrefix("Cookie:").removePrefix("cookie:").trim() }
            .flatMap { it.split(';').asSequence() }
            .mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) return@mapNotNull null
                val name = pair.substring(0, index).trim()
                if (name.isEmpty() || name.any { it.isWhitespace() || it == ',' }) return@mapNotNull null
                CookieDraft(name, pair.substring(index + 1).trim(), host, domainWide, expiresAt = expires)
            }
            .associateBy { it.name }.values.toList()
    }

    private fun parseJson(text: String, fallbackHost: String, now: Long): List<CookieDraft>? = try {
        val array = if (text.startsWith("{")) JSONArray().put(JSONObject(text)) else JSONArray(text)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("name").trim()
                if (name.isEmpty()) continue
                val rawDomain = item.optString("domain").trim().ifEmpty { fallbackHost }
                val host = rawDomain.trimStart('.').lowercase()
                if ("http://$host/".toHttpUrlOrNull() == null) continue
                val hostOnly = if (item.has("hostOnly")) item.optBoolean("hostOnly") else !rawDomain.startsWith('.')
                val session = item.optBoolean("session", !item.has("expirationDate"))
                val expiresAt = if (session) null else (item.optDouble("expirationDate", Double.NaN) * 1000)
                    .takeIf { !it.isNaN() }?.toLong()
                if (expiresAt != null && expiresAt <= now) continue
                add(CookieDraft(
                    name = name,
                    value = item.optString("value"),
                    host = host,
                    domainWide = !hostOnly,
                    path = item.optString("path").ifEmpty { "/" },
                    secure = item.optBoolean("secure", false),
                    httpOnly = item.optBoolean("httpOnly", false),
                    sameSite = when (item.optString("sameSite").lowercase()) {
                        "no_restriction", "none" -> 0
                        "lax" -> 1
                        "strict" -> 2
                        else -> -1
                    },
                    expiresAt = expiresAt,
                ))
            }
        }
    } catch (_: JSONException) {
        null
    }

    private fun httpDate(time: Long): String = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("GMT") }
        .format(Date(time))
}
