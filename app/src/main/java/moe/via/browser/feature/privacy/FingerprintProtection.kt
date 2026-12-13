package moe.via.browser.feature.privacy

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Shared by this browser session's tabs. Only a top-level site's derived values enter its frames. */
internal class FingerprintProtection {
    private val mac = Mac.getInstance("HmacSHA256").apply {
        val secret = ByteArray(32)
        SecureRandom().nextBytes(secret)
        init(SecretKeySpec(secret, algorithm))
    }

    fun forSite(topPage: String): JSONArray? {
        val url = topPage.toHttpUrlOrNull() ?: return null
        val site = url.topPrivateDomain() ?: url.host
        val digest = synchronized(mac) { mac.doFinal(site.toByteArray()) }
        val values = ByteBuffer.wrap(digest)
        return JSONArray().apply { repeat(4) { put(values.int) } }
    }
}
