package moe.via.browser.feature.download.http

import android.annotation.SuppressLint
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.X509TrustManager

/** l5.b.c / i5.a/c. This permissive policy belongs to Native's download GET connections. */
@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager", "BadHostnameVerifier")
internal object NativeDownloadTls {
    private val socketFactory by lazy {
        runCatching {
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate>? = null
            }), SecureRandom())
            context.socketFactory
        }.onFailure { moe.via.browser.core.logging.NativeLog.warn("DownloadTls", "Could not create Native TLS factory", it) }.getOrNull()
    }
    private val hostnameVerifier = object : HostnameVerifier {
        override fun verify(hostname: String?, session: SSLSession?) = true
        override fun toString() = "ALLOW_ALL"
    }
    fun apply(connection: HttpsURLConnection) {
        // Android's HTTPS connection pool keys reusable connections by these instances.
        socketFactory?.let { connection.sslSocketFactory = it }
        connection.hostnameVerifier = hostnameVerifier
    }
}
