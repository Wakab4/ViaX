package moe.via.browser.feature.adblock.update

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.DigestInputStream
import moe.via.browser.feature.adblock.data.FilterProvenance

/** Publish a complete subscription so a failed refresh cannot discard existing exception rules. */
internal object NativeFilterDownload {
    fun download(url: String, path: String?, secure: Boolean): String? {
        return once(url, path, secure) ?: mirror(url)?.let { once(it, path, secure) }
    }
    private fun once(url: String, path: String?, secure: Boolean): String? {
        if (url.isEmpty() || path.isNullOrEmpty()) return null
        val target = File(path)
        var connection: HttpURLConnection? = null
        var temporary: File? = null
        return try {
            val response = open(url, secure) ?: return null
            connection = response
            if (response.responseCode != HttpURLConnection.HTTP_OK) return null
            val mime = response.contentType?.substringBefore(';')?.trim().orEmpty()
            if (mime.equals("text/html", true) || mime.equals("application/xhtml+xml", true)) return null
            val file = File.createTempFile(".subscription-", ".tmp", target.absoluteFile.parentFile)
            temporary = file
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = DigestInputStream(response.inputStream, digest).use { input ->
                file.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            val expected = response.contentLengthLong
            if (response.contentEncoding == null && expected >= 0 && bytes != expected) return null
            if (Thread.currentThread().isInterrupted) return null
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            FilterProvenance.encode(digest.digest())
        } catch (_: Exception) { null }
        finally { temporary?.delete(); connection?.disconnect() }
    }
    private fun open(address: String, secure: Boolean): HttpURLConnection? {
        var url = URL(address)
        repeat(6) {
            if (url.protocol != "https" && (secure || url.protocol != "http")) return null
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000; connection.readTimeout = 30_000
                connection.setRequestProperty("Accept", "text/plain, application/octet-stream;q=0.9, */*;q=0.5")
                connection.setRequestProperty("User-Agent", USER_AGENT)
                if (connection.responseCode !in setOf(301,302,303,307,308)) return connection
                val next = connection.getHeaderField("Location")
                if (next == null) { connection.disconnect(); return null }
                url = URL(url, next)
            } catch (error: Exception) { connection.disconnect(); throw error }
            connection.disconnect()
        }
        return null
    }
    private fun mirror(url: String): String? {
        if (url.isEmpty() || url.startsWith("https://fastly.jsdelivr.net/")) return null
        return when {
            url.startsWith("https://cdn.jsdelivr.net/") && url.length > 25 -> "https://fastly.jsdelivr.net/" + url.substring(25)
            url.startsWith("https://raw.githubusercontent.com/") && url.length > 34 -> {
                val first = url.indexOf('/', 34)
                val second = if (first < 0) -1 else url.indexOf('/', first + 1)
                if (second <= 0) null else "https://fastly.jsdelivr.net/gh/" + url.substring(34, second) + '@' + url.substring(second + 1)
            }
            url.startsWith("https://github.com/") && url.length > 19 -> "https://fastly.jsdelivr.net/gh/" + url.substring(19).replace("/blob/", "@")
            url.startsWith("https://unpkg.com/") && url.length > 18 -> "https://fastly.jsdelivr.net/npm/" + url.substring(18)
            else -> null
        }
    }
    private const val USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_4) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/83.0.4103.116 Safari/537.36"
}
