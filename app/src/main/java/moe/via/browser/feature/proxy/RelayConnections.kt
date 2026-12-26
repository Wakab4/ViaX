package moe.via.browser.feature.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.core.logging.NativeLog
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A loopback connection can outlive the network that carried its upstream socket. */
internal class RelayConnections(context: Context) {
    private val active = ConcurrentHashMap.newKeySet<Connection>()
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "proxy-idle").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var generation = 0L
    private var standby: Standby? = null

    // A standby is single-use. It has no destination, no application bytes and no client yet.
    private class Standby(val owner: LocalProxyRelay) {
        val transport = Socket(Proxy.NO_PROXY)
        val started = SystemClock.elapsedRealtime()
        var ready: Socket? = null
        var expiry: ScheduledFuture<*>? = null

        fun close() {
            expiry?.cancel(false)
            runCatching { transport.close() }
            runCatching { ready?.close() }
        }
    }

    init {
        // One callback for the process, including downloads that outlive the browser activity.
        try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var current = connectivity.activeNetwork

                override fun onAvailable(network: Network) {
                    if (current != null && current != network) disconnectOldNetwork()
                    current = network
                }

                override fun onLost(network: Network) {
                    if (current != network) return
                    current = null
                    disconnectOldNetwork()
                }
            })
        } catch (failure: RuntimeException) {
            NativeLog.warn("BrowserProxy", "Network observer unavailable: ${failure.javaClass.simpleName}")
        }
    }

    private fun disconnectOldNetwork() {
        // Snapshot under the same lock as acquire. Reconnects arriving during cleanup stay open.
        val previous = synchronized(this) {
            generation++
            standby?.let { discard(it) }
            active.toTypedArray()
        }
        previous.forEach { it.close() }
    }

    @Synchronized private fun discard(slot: Standby) {
        if (standby !== slot) return
        standby = null
        slot.close()
    }

    @Synchronized fun retire(owner: LocalProxyRelay) {
        standby?.takeIf { it.owner === owner }?.let { discard(it) }
    }

    @Synchronized fun prepare(owner: LocalProxyRelay, source: Connection?, open: (Socket, Long) -> Socket) {
        if (owner.closed || standby != null || active.size >= LIMIT - 1) return
        if (source != null && source.generation != generation) return
        val network = generation
        val slot = Standby(owner)
        standby = slot
        slot.expiry = timer.schedule({ discard(slot) }, STANDBY_TIMEOUT, TimeUnit.MILLISECONDS)
        try {
            BrowserExecutors.io.execute {
                val prepared = try { open(slot.transport, network) } catch (_: Exception) {
                    discard(slot)
                    return@execute
                }
                val retained = synchronized(this) {
                    if (standby === slot) slot.ready = prepared
                    standby === slot
                }
                if (!retained) runCatching { prepared.close() }
            }
        } catch (_: RejectedExecutionException) {
            discard(slot)
        }
    }

    /** Never queue an incoming request behind a speculative connection. */
    @Synchronized fun take(owner: LocalProxyRelay, connection: Connection): Socket? {
        val slot = standby ?: return null
        if (slot.owner !== owner || generation != connection.generation) return null
        if (SystemClock.elapsedRealtime() - slot.started >= STANDBY_TIMEOUT) {
            discard(slot)
            return null
        }
        val ready = slot.ready ?: return null
        connection.attach(slot.transport)
        slot.expiry?.cancel(false)
        standby = null
        return ready
    }

    @Synchronized fun acquire(client: Socket): Connection? {
        if (active.size >= LIMIT) {
            val oldest = active.minByOrNull { it.lastActivity }
            if (oldest != null && oldest.idleFor() >= RECLAIM_AFTER) oldest.close()
            if (active.size >= LIMIT) return null
        }
        if (active.size == LIMIT - 1) standby?.let { discard(it) }
        val connection = Connection(client, generation)
        active.add(connection)
        connection.watch()
        return connection
    }

    inner class Connection(val client: Socket, val generation: Long) : AutoCloseable {
        private var transport: Socket? = null
        @Volatile var lastActivity = SystemClock.elapsedRealtime()
            private set
        private var expiry: ScheduledFuture<*>? = null

        fun idleFor() = SystemClock.elapsedRealtime() - lastActivity

        @Synchronized fun watch() {
            if (client.isClosed) return
            val remaining = IDLE_TIMEOUT - idleFor()
            if (remaining <= 0) close()
            else expiry = timer.schedule(::watch, remaining, TimeUnit.MILLISECONDS)
        }

        @Synchronized fun attach(socket: Socket) {
            if (client.isClosed) throw IOException("Proxy client disconnected")
            transport = socket
        }

        // Count both directions, so a long download or upload never expires for lack of reverse traffic.
        fun input(socket: Socket) = BufferedInputStream(object : FilterInputStream(socket.getInputStream()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, length)
                if (count > 0) lastActivity = SystemClock.elapsedRealtime()
                return count
            }
        })

        @Synchronized override fun close() {
            if (!active.remove(this)) return
            expiry?.cancel(false)
            // Close the underlying TCP socket even when a TLS stream is blocked in a write.
            runCatching { transport?.close() }
            runCatching { client.close() }
        }
    }

    private companion object {
        const val LIMIT = 128
        const val RECLAIM_AFTER = 30_000L
        const val IDLE_TIMEOUT = 5 * 60_000L
        const val STANDBY_TIMEOUT = 10_000L
    }
}
