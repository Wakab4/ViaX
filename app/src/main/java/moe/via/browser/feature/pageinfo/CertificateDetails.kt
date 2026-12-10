package moe.via.browser.feature.pageinfo

import android.content.Context
import moe.via.browser.R

import android.net.http.SslCertificate
import android.os.Build
import android.text.Html
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.DateFormat

object CertificateDetails {
    fun text(context: Context, certificate: SslCertificate?): CharSequence {
        if (certificate == null) return context.getString(R.string.ui_no_certificate)
        val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT)
        fun value(text: String?) = Html.escapeHtml(text?.takeIf(String::isNotBlank) ?: " - ")
        fun label(id: Int) = Html.escapeHtml(context.getString(id))
        val to = certificate.issuedTo
        val by = certificate.issuedBy
        val html = buildString {
            append("<b>${label(R.string.ui_cert_issued_to)}</b><br><b>${label(R.string.ui_cert_common_name)}</b><br>${value(to.cName)}<br>")
            append("<b>${label(R.string.ui_cert_organization)}</b><br>${value(to.oName)}<br><b>${label(R.string.ui_cert_unit)}</b><br>${value(to.uName)}<br><br>")
            append("<b>${label(R.string.ui_cert_issuer)}</b><br><b>${label(R.string.ui_cert_common_name)}</b><br>${value(by.cName)}<br><b>${label(R.string.ui_cert_organization)}</b><br>${value(by.oName)}<br><br>")
            append("<b>${label(R.string.ui_cert_validity)}</b><br><b>${label(R.string.ui_cert_issued_on)}</b><br>${value(date.format(certificate.validNotBeforeDate))}<br>")
            append("<b>${label(R.string.ui_cert_expires_on)}</b><br>${value(date.format(certificate.validNotAfterDate))}<br>")
            val x509 = x509(certificate)
            if (x509 != null) {
                append("<br><b>${label(R.string.ui_cert_fingerprint)}</b><br><b>${label(R.string.ui_cert_certificate)}</b><br>${fingerprint(x509.encoded)}<br>")
                append("<b>${label(R.string.ui_cert_public_key)}</b><br>${fingerprint(x509.publicKey.encoded)}<br>")
            }
        }
        return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY)
    }
    private fun x509(certificate: SslCertificate): X509Certificate? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) certificate.x509Certificate
        else SslCertificate.saveState(certificate).getByteArray("x509-certificate")?.let {
            CertificateFactory.getInstance("X.509").generateCertificate(it.inputStream()) as X509Certificate
        }
    }.getOrNull()
    private fun fingerprint(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(":") { "%02X".format(it.toInt() and 255) }
}
