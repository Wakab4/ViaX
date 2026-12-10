package moe.via.browser.feature.sync.network

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

open class SyncNetworkException(message: String, val status: Int = 0) : IOException(message)

internal class CloudPasswordException : SyncNetworkException(AppStrings.getString(R.string.ui_sync_bad_password))

internal object SyncHttp {
    val dav = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    val cloudGet = dav.newBuilder().connectTimeout(7, TimeUnit.SECONDS).readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS).build()
    val cloudPost = dav.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS).build()

    fun execute(client: OkHttpClient, request: Request, operation: SyncOperation): Response {
        operation.check()
        val call = client.newCall(request)
        operation.attach(call)
        try { return call.execute() }
        catch (_: IOException) { operation.check(); throw SyncNetworkException(AppStrings.getString(R.string.ui_sync_network_error)) }
        // Keep the call registered through response-body reads, not merely until headers arrive.
        // finish()/cancel() releases the bounded per-operation set after all bodies have been closed.
    }
}
