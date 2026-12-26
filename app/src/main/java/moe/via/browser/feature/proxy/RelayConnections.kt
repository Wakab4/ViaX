package moe.via.browser.feature.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import moe.via.browser.core.logging.NativeLog
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A loopback connection can outlive the network that carried its upstream socket. */
internal class RelayConnections(context: Context) {
    private val active = ConcurrentHashMap.newKeySet<Connection>()
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "proxy-idle").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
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
        val previous = synchronized(this) { active.toTypedArray() }
        previous.forEach { it.close() }
    }

    @Synchronized fun acquire(client: Socket): Connection? {
        if (active.size >= LIMIT) {
            val oldest = active.minByOrNull { it.lastActivity }
            if (oldest != null && oldest.idleFor() >= RECLAIM_AFTER) oldest.close()
            if (active.size >= LIMIT) return null
        }
        val connection = Connection(client)
        active.add(connection)
        connection.watch()
        return connection
    }

    inner class Connection(val client: Socket) : AutoCloseable {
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

        @Synchronized fun newSocket(): Socket {
            if (client.isClosed) throw IOException("Proxy client disconnected")
            return Socket(Proxy.NO_PROXY).also { transport = it }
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
    }
}
