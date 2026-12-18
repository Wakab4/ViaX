package moe.via.browser.feature.dns

import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal class DohResolver(server: DohServer) {
    private class Entry(val addresses: List<InetAddress>, val expires: Long)

    private val dns = DnsOverHttps.Builder()
        .client(client)
        .url(server.url)
        .resolvePrivateAddresses(true)
        .apply {
            if (server.bootstrap.isNotEmpty()) {
                bootstrapDnsHosts(server.bootstrap.map { requireNotNull(numericAddress(it)) })
            }
        }
        .build()

    // WebView sends every connection through the relay unresolved, so cache answers instead of
    // issuing a DoH round trip for each new connection to the same host.
    private val cache = ConcurrentHashMap<String, Entry>()

    fun lookup(host: String): List<InetAddress> {
        numericAddress(host)?.let { return listOf(it) }
        val key = host.lowercase()
        val now = SystemClock.elapsedRealtime()
        cache[key]?.takeIf { it.expires > now }?.let { return it.addresses }
        val addresses = dns.lookup(host)
        if (cache.size >= CACHE_LIMIT) cache.entries.removeIf { it.value.expires <= now }
        if (cache.size < CACHE_LIMIT) cache[key] = Entry(addresses, now + CACHE_TTL)
        return addresses
    }

    private companion object {
        const val CACHE_TTL = 60_000L
        const val CACHE_LIMIT = 512
        val client = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
