package moe.via.browser.feature.proxy

import android.net.InetAddresses
import android.os.Build
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress

internal object Socks5Tunnel {
    fun negotiate(input: InputStream, output: OutputStream, proxy: ProxyEndpoint) {
        val method = if (proxy.hasCredentials) 2 else 0
        output.write(byteArrayOf(5, 1, method.toByte()))
        output.flush()
        if (input.read() != 5 || input.read() != method) throw IOException("SOCKS5 method rejected")
    }

    fun connect(input: InputStream, output: OutputStream, proxy: ProxyEndpoint, host: String, port: Int) {
        val reader = DataInputStream(input)
        val out = BufferedOutputStream(output, 512)

        if (proxy.hasCredentials) {
            val username = proxy.username.toByteArray(Charsets.UTF_8)
            val password = proxy.password.toByteArray(Charsets.UTF_8)
            try {
                out.write(1)
                out.write(username.size)
                out.write(username)
                out.write(password.size)
                out.write(password)
                out.flush()
            } finally {
                username.fill(0)
                password.fill(0)
            }
            if (reader.readUnsignedByte() != 1 || reader.readUnsignedByte() != 0) throw IOException("SOCKS5 authentication rejected")
        }

        out.write(byteArrayOf(5, 1, 0))
        val literal = numericAddress(host)
        if (literal == null) {
            val domain = host.toByteArray(Charsets.US_ASCII)
            if (domain.size !in 1..255) throw IOException("Invalid SOCKS5 destination")
            out.write(3)
            out.write(domain.size)
            out.write(domain)
        } else {
            out.write(if (literal.size == 4) 1 else 4)
            out.write(literal)
        }
        out.write(port ushr 8 and 0xff)
        out.write(port and 0xff)
        out.flush()
        if (reader.readUnsignedByte() != 5 || reader.readUnsignedByte() != 0 || reader.readUnsignedByte() != 0) {
            throw IOException("SOCKS5 connection rejected")
        }
        val replySize = when (reader.readUnsignedByte()) {
            1 -> 4
            3 -> reader.readUnsignedByte()
            4 -> 16
            else -> throw IOException("Invalid SOCKS5 reply")
        }
        reader.readFully(ByteArray(replySize + 2))
    }

    // Pass hostnames to the upstream proxy. Only parse local IP literals here.
    private fun numericAddress(host: String): ByteArray? {
        if (Build.VERSION.SDK_INT >= 29) return if (InetAddresses.isNumericAddress(host)) InetAddresses.parseNumericAddress(host).address else null
        if (':' in host) return InetAddress.getByName(host).address
        val parts = host.split('.')
        if (parts.size != 4) return null
        return ByteArray(4) { index ->
            val octet = parts[index].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            octet.toByte()
        }
    }
}
