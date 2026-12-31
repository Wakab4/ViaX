package moe.via.browser.feature.proxy

import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.core.logging.NativeLog
import moe.via.browser.feature.dns.DohResolver
import moe.via.browser.feature.dns.DohServer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.RejectedExecutionException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal sealed interface RelayRoute {
    data class Upstream(val endpoint: ProxyEndpoint) : RelayRoute
    data class SecureDns(val server: DohServer) : RelayRoute
}

internal class LocalProxyRelay(val route: RelayRoute, private val connections: RelayConnections) : AutoCloseable {
    private val upstream = (route as? RelayRoute.Upstream)?.endpoint
    private val resolver = (route as? RelayRoute.SecureDns)?.let { DohResolver(it.server) }
    private val tlsFactory by lazy { SSLSocketFactory.getDefault() as SSLSocketFactory }
    private data class WorkingAddress(val network: Long, val address: InetAddress)
    @Volatile private var preferred: WorkingAddress? = null
    @Volatile private var resumeWarmupAt = 0L
    @Volatile var closed = false
        private set
    private var server = listen(loopback())
    val address = server.localSocketAddress as InetSocketAddress
    val rule get() = "http://${proxyAuthority(address.address.hostAddress!!, address.port)}"

    init { BrowserExecutors.io.execute(::accept) }

    private fun accept() {
        var delay = 100L
        while (!closed) {
            val client = try {
                if (server.isClosed) synchronized(this) {
                    if (closed) return
                    server = listen(address)
                }
                server.accept()
            } catch (failure: Exception) {
                if (closed) return
                // A failed accept (e.g. an aborted connection) must not retire the WebView proxy.
                if (delay == 100L) NativeLog.warn("BrowserProxy", "Retrying accept: ${failure.javaClass.simpleName}")
                SystemClock.sleep(delay)
                if (delay >= 800L) runCatching { server.close() }
                delay = minOf(delay * 2, 2_000L)
                continue
            }
            delay = 100L
            // Any failure while dispatching must only drop this client. If the accept loop dies,
            // WebView keeps connecting to a listener nobody serves and every page times out.
            var connection: RelayConnections.Connection? = null
            try {
                connection = if (closed) null else connections.acquire(client)
                if (connection == null) {
                    runCatching { client.close() }
                    continue
                }
                val accepted = connection
                BrowserExecutors.io.execute {
                    try { accepted.use(::forward) } catch (_: Exception) {
                        // A disconnected client only ends its own request.
                    }
                }
            } catch (failure: Throwable) {
                if (failure !is RejectedExecutionException) {
                    NativeLog.warn("BrowserProxy", "Dropping client: ${failure.javaClass.simpleName}")
                }
                connection?.close() ?: runCatching { client.close() }
            }
        }
    }

    private fun forward(connection: RelayConnections.Connection) {
        val client = connection.client
        client.tcpNoDelay = true
        client.soTimeout = CONNECT_TIMEOUT
        val clientInput = connection.input(client)
        val clientOutput = client.getOutputStream()
        val request = ProxyHttpHead.read(clientInput) ?: return
        val target = Target.parse(request.line) ?: run {
            error(client, "400 Bad Request")
            return
        }
        var startedResponse = false
        try {
            val httpProxy = upstream != null && upstream.protocol != ProxyProtocol.SOCKS5
            val (socket, remoteInput) = open(target, connection)
            socket.use { remote ->
                val remoteOutput = remote.getOutputStream()
                if (target.connect) {
                    writeProxyHead(clientOutput, "HTTP/1.1 200 Connection Established")
                    startedResponse = true
                    if (upstream != null) {
                        preferred = WorkingAddress(connection.generation, remote.inetAddress)
                        preconnect(connection)
                    }
                    tunnel(connection, clientInput, remote, remoteInput)
                    return
                }

                val upload = request.hasRequestBody
                val requestTarget = if (httpProxy) target.absoluteForm else target.originForm
                request.forward(remoteOutput, "${target.method} $requestTarget HTTP/1.1", target.hostHeader,
                    if (httpProxy) upstream?.basicAuthorization() else null, keepUpgrade = request.upgrading)
                client.soTimeout = BODY_TIMEOUT
                remote.soTimeout = BODY_TIMEOUT
                if (upload) BrowserExecutors.io.execute {
                    try { request.copyBody(clientInput, remoteOutput, throughEof = false) }
                    catch (_: IOException) { connection.close() }
                }

                val (head, status) = response(remoteInput) { interim -> interim.forward(clientOutput, interim = true) }
                if (httpProxy && status == 407) throw IOException("HTTP proxy authentication rejected")
                val switching = status == 101 && request.upgrading && head.upgrading && !upload
                startedResponse = true
                head.forward(clientOutput, keepUpgrade = switching)
                if (switching) tunnel(connection, clientInput, remote, remoteInput)
                else if (target.method != "HEAD" && status >= 200 && status != 204 && status != 304) {
                    head.copyBody(remoteInput, clientOutput, throughEof = true)
                }
            }
        } catch (failure: IOException) {
            if (!startedResponse) error(client, "502 Bad Gateway") else throw failure
        }
    }

    private fun open(target: Target, connection: RelayConnections.Connection): Pair<Socket, InputStream> {
        val proxy = upstream
        if (proxy == null) {
            val socket = connect(connection, requireNotNull(resolver).lookup(target.host), target.port)
            return socket to connection.input(socket)
        }
        if (target.connect) {
            val ready = connections.take(this, connection)
            if (ready != null) {
                try {
                    // A parked socket must answer quickly; a silently dropped one falls back to a fresh dial.
                    ready.soTimeout = ADDRESS_TIMEOUT
                    return establish(ready, connection, proxy, target)
                } catch (failure: IOException) {
                    // A proxy may reap an unused socket. Only retry transport loss before the
                    // local CONNECT response, never a rejection, an HTTP body or tunnel traffic.
                    if (failure !is EOFException && failure !is SocketException && failure !is SSLException &&
                        failure !is SocketTimeoutException) throw failure
                    // Avoid repeatedly paying for idle sockets on proxies that close them immediately.
                    resumeWarmupAt = SystemClock.elapsedRealtime() + WARMUP_BACKOFF
                    preferred = null
                }
            }
        }
        val socket = connect(connection, proxyAddresses(proxy, connection.generation), proxy.port)
        return establish(prepare(socket, proxy), connection, proxy, target)
    }

    private fun establish(socket: Socket, connection: RelayConnections.Connection, proxy: ProxyEndpoint,
        target: Target): Pair<Socket, InputStream> {
        try {
            val input = connection.input(socket)
            val output = socket.getOutputStream()
            if (proxy.protocol == ProxyProtocol.SOCKS5) {
                Socks5Tunnel.connect(input, output, proxy, target.host, target.port)
            } else if (target.connect) {
                val headers = listOfNotNull(ProxyHeader("Host", target.authority),
                    proxy.basicAuthorization()?.let { ProxyHeader("Proxy-Authorization", it) })
                writeProxyHead(output, "CONNECT ${target.authority} HTTP/1.1", headers)
                if (response(input).second !in 200..299) throw IOException("Proxy CONNECT rejected")
            }
            return socket to input
        } catch (failure: Exception) {
            runCatching { socket.close() }
            throw failure
        }
    }

    private fun proxyAddresses(proxy: ProxyEndpoint, network: Long): List<InetAddress> {
        val addresses = InetAddress.getAllByName(proxy.host)
        // Keep system DNS expiry and ordering, except for a known working address on this network.
        val last = preferred?.takeIf { it.network == network }?.address
        if (last != null && addresses.size > 1 && addresses[0] != last && last in addresses) {
            return listOf(last) + addresses.filterNot { it == last }
        }
        return addresses.asList()
    }

    fun preconnect(source: RelayConnections.Connection? = null) {
        val proxy = upstream ?: return
        if (SystemClock.elapsedRealtime() < resumeWarmupAt) return
        connections.prepare(this, source) { socket, network ->
            val address = proxyAddresses(proxy, network).firstOrNull() ?: throw IOException("No proxy address")
            connectSocket(socket, address, proxy.port, ADDRESS_TIMEOUT)
            prepare(socket, proxy)
        }
    }

    private fun connectSocket(socket: Socket, address: InetAddress, port: Int, timeout: Int) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(InetSocketAddress(address, port), timeout)
        socket.soTimeout = CONNECT_TIMEOUT
        detectDeadPeer(socket)
    }

    /**
     * Tunnels have no read timeout. After sleep, NAT expiry or an upstream restart the peer can vanish
     * without a RST; the default 2 h keepalive would leave WebView writing into a black hole and the
     * page timing out. Abort unacknowledged writes and probe idle sockets within about a minute.
     */
    private fun detectDeadPeer(socket: Socket) {
        try {
            ParcelFileDescriptor.fromSocket(socket).use { descriptor ->
                val fd = descriptor.fileDescriptor
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPIDLE, KEEPALIVE_IDLE)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPINTVL, KEEPALIVE_INTERVAL)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPCNT, KEEPALIVE_COUNT)
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_USER_TIMEOUT, USER_TIMEOUT)
            }
        } catch (_: Exception) {
            // The idle watcher in RelayConnections remains as the fallback.
        }
    }

    private fun connect(connection: RelayConnections.Connection, addresses: List<InetAddress>, port: Int): Socket {
        val deadline = SystemClock.elapsedRealtime() + CONNECT_TIMEOUT
        var failure: IOException? = null
        for (address in addresses) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            val timeout = if (addresses.size == 1) remaining else minOf(remaining, ADDRESS_TIMEOUT.toLong())
            val socket = Socket(Proxy.NO_PROXY)
            try {
                connection.attach(socket)
                connectSocket(socket, address, port, timeout.toInt())
                return socket
            } catch (error: IOException) {
                runCatching { socket.close() }
                failure = error
            }
        }
        throw IOException("Unable to connect", failure)
    }

    private fun prepare(socket: Socket, upstream: ProxyEndpoint): Socket {
        try {
            if (upstream.protocol == ProxyProtocol.SOCKS5) {
                Socks5Tunnel.negotiate(socket.getInputStream(), socket.getOutputStream(), upstream)
            }
            if (upstream.protocol != ProxyProtocol.HTTPS) return socket
            return (tlsFactory.createSocket(socket, upstream.host, upstream.port, true) as SSLSocket).apply {
                soTimeout = CONNECT_TIMEOUT
                sslParameters = sslParameters.apply {
                    endpointIdentificationAlgorithm = "HTTPS"
                    if (Build.VERSION.SDK_INT >= 29) applicationProtocols = arrayOf("http/1.1")
                }
                startHandshake()
            }
        } catch (failure: Exception) {
            runCatching { socket.close() }
            if (failure is IOException) throw failure
            throw IOException("Unable to open proxy connection", failure)
        }
    }

    private fun response(input: InputStream, interim: (ProxyHttpHead) -> Unit = {}): Pair<ProxyHttpHead, Int> {
        while (true) {
            val head = ProxyHttpHead.read(input) ?: throw EOFException()
            val parts = head.line.split(' ', limit = 3)
            val status = parts.getOrNull(1)?.toIntOrNull()
            if (!parts.first().startsWith("HTTP/1.") || status == null || status !in 100..599) throw IOException("Invalid proxy response")
            if (status == 101 || status >= 200) return head to status
            interim(head)
        }
    }

    private fun tunnel(connection: RelayConnections.Connection, clientInput: InputStream, remote: Socket, remoteInput: InputStream) {
        val client = connection.client
        // RelayConnections measures inactivity across both directions, including blocked writes.
        client.soTimeout = 0
        remote.soTimeout = 0
        BrowserExecutors.io.execute {
            try {
                clientInput.copyTo(remote.getOutputStream(), 16_384)
            } catch (_: IOException) {
                // The peer may already be closing this connection.
            } finally {
                connection.close()
            }
        }
        try {
            remoteInput.copyTo(client.getOutputStream(), 64 * 1024)
        } finally {
            connection.close()
        }
    }

    // Stop accepting new connections. Existing transfers can finish on their original route.
    @Synchronized override fun close() {
        closed = true
        connections.retire(this)
        runCatching { server.close() }
    }

    private data class Target(val method: String, val host: String, val port: Int,
        val absoluteForm: String, val originForm: String) {
        val connect get() = method == "CONNECT"
        val authority get() = proxyAuthority(host, port)
        val hostHeader get() = if (port != 80) authority else if (':' in host) "[$host]" else host

        companion object {
            fun parse(line: String): Target? {
                val parts = line.split(' ')
                if (parts.size != 3 || parts[2] !in setOf("HTTP/1.1", "HTTP/1.0")) return null
                val (method, destination) = parts
                if (method.isEmpty() || !method.all(::httpTokenCharacter)) return null
                if (method == "CONNECT") {
                    val uri = runCatching { URI("http://$destination") }.getOrNull() ?: return null
                    if (uri.rawAuthority != destination || uri.rawUserInfo != null || uri.port !in 1..65535) return null
                    val host = "http://$destination".toHttpUrlOrNull()?.host ?: return null
                    return Target(method, host, uri.port, "", "")
                }
                val requestUrl = if (destination.startsWith("ws://", true)) "http://" + destination.substring(5) else destination
                val url = requestUrl.toHttpUrlOrNull() ?: return null
                if (url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
                val origin = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
                return Target(method, url.host, url.port, url.toString(), origin)
            }
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT = 20_000
        private const val ADDRESS_TIMEOUT = 5_000
        private const val WARMUP_BACKOFF = 60_000L
        private const val BODY_TIMEOUT = 120_000
        // Linux <netinet/tcp.h>; not every API level exposes these in OsConstants.
        private const val TCP_KEEPIDLE = 4
        private const val TCP_KEEPINTVL = 5
        private const val TCP_KEEPCNT = 6
        private const val TCP_USER_TIMEOUT = 18
        private const val KEEPALIVE_IDLE = 45
        private const val KEEPALIVE_INTERVAL = 10
        private const val KEEPALIVE_COUNT = 3
        private const val USER_TIMEOUT = 30_000

        private fun loopback(): InetSocketAddress {
            // Use an unadvertised loopback address and an OS-assigned port for this process.
            val bytes = ByteArray(4).also(SecureRandom()::nextBytes)
            bytes[0] = 127
            if (bytes[3] == 0.toByte() || bytes[3] == (-1).toByte()) bytes[3] = 1
            return InetSocketAddress(InetAddress.getByAddress(bytes), 0)
        }

        private fun listen(address: InetSocketAddress): ServerSocket {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(address)
                return socket
            } catch (error: IOException) {
                socket.close()
                throw error
            }
        }

        private fun error(client: Socket, status: String) {
            writeProxyHead(client.getOutputStream(), "HTTP/1.1 $status",
                listOf(ProxyHeader("Connection", "close"), ProxyHeader("Content-Length", "0")))
        }
    }
}
