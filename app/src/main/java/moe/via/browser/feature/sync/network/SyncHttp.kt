package moe.via.browser.feature.sync.network

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal class SyncNetworkException(message: String, val status: Int = 0) : IOException(message)

internal object SyncHttp {
    private val dav = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()

    // Keep hostname verification and never extend a server's opt-in to a redirected request.
    fun client(trustSelfSigned: Boolean): OkHttpClient {
        if (!trustSelfSigned) return dav
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val system = factory.trustManagers.filterIsInstance<X509TrustManager>().single()
        val trust = object : X509TrustManager by system {
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (rejected: CertificateException) {
                    val leaf = chain.singleOrNull() ?: throw rejected
                    if (leaf.issuerX500Principal != leaf.subjectX500Principal) throw rejected
                    try {
                        leaf.checkValidity()
                        leaf.verify(leaf.publicKey)
                    } catch (_: GeneralSecurityException) {
                        throw rejected
                    }
                }
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return dav.newBuilder().sslSocketFactory(tls.socketFactory, trust).followRedirects(false).build()
    }

    fun execute(client: OkHttpClient, request: Request, operation: SyncOperation): Response {
        operation.check()
        val call = client.newCall(request)
        operation.attach(call)
        try {
            return call.execute()
        } catch (error: IOException) {
            operation.check()
            val label = when (error) {
                is UnknownHostException -> R.string.ui_sync_dns_error
                is ConnectException -> R.string.ui_sync_connection_failed
                is SocketTimeoutException -> R.string.ui_sync_timeout
                is SSLPeerUnverifiedException -> R.string.ui_sync_certificate_error
                is SSLException -> if (generateSequence<Throwable>(error) { it.cause }.take(5).any { it is CertificateException })
                    R.string.ui_sync_certificate_error else R.string.ui_sync_tls_error
                else -> R.string.ui_sync_network_error
            }
            val reason = generateSequence<Throwable>(error) { it.cause }.take(2).joinToString(" → ") { it.javaClass.simpleName }
            throw SyncNetworkException(AppStrings.getString(label) + " (${request.method}, $reason)")
        }
    }
}
