package moe.via.browser.browser.page.ssl

import android.content.Context
import moe.via.browser.R

import android.net.http.SslError

/** Native preference bits are deliberately independent of Android's primaryError ordinals. */
internal object SslWarning {
    private val errors = listOf(
        Triple(SslError.SSL_UNTRUSTED, 1, R.string.settings_ssl_untrusted),
        Triple(SslError.SSL_DATE_INVALID, 2, R.string.settings_ssl_date),
        Triple(SslError.SSL_EXPIRED, 4, R.string.settings_ssl_expired),
        Triple(SslError.SSL_IDMISMATCH, 8, R.string.settings_ssl_domain),
        Triple(SslError.SSL_NOTYETVALID, 16, R.string.settings_ssl_future),
        Triple(SslError.SSL_INVALID, 32, R.string.settings_ssl_invalid)
    )

    fun mask(error: SslError): Int = errors.fold(0) { mask, (type, flag, _) -> if (error.hasError(type)) mask or flag else mask }
    fun lines(context: Context, error: SslError): String = buildString {
        errors.forEach { (type, _, text) -> if (error.hasError(type)) append("- ").append(context.getString(text)).append('\n') }
    }

    /** GP i0.f uses its own authority slice and preserves host casing. */
    fun host(url: String?): String {
        val text = url.orEmpty()
        val scheme = text.indexOf("://")
        if (scheme < 0) return ""
        val start = scheme + 3
        val end = text.indexOf('/', start).takeIf { it >= 0 } ?: text.length
        return text.substring(start, end).substringBefore(':')
    }
}
