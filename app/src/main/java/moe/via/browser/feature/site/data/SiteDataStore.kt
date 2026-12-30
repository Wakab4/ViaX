package moe.via.browser.feature.site.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class SiteDataAddress(val url: String, val origin: String, val host: String, val site: String) {
    companion object {
        fun parse(raw: String, allowBareHost: Boolean = false): SiteDataAddress? {
            val text = raw.trim()
            if (text.isEmpty() || text.any(Char::isWhitespace)) return null
            val input = if (allowBareHost && "://" !in text) "https://$text" else text
            val parsed = input.toHttpUrlOrNull() ?: return null
            val address = parsed.newBuilder().username("").password("").query(null).fragment(null).build()
            return SiteDataAddress(
                address.toString(),
                address.newBuilder().encodedPath("/").build().toString().removeSuffix("/"),
                address.host,
                address.topPrivateDomain() ?: address.host,
            )
        }
    }
}

internal data class SiteDataEntry(val site: String, val addresses: List<SiteDataAddress>, val bytes: Long)

internal data class OriginStorageEntry(
    val address: SiteDataAddress,
    val rawOrigins: Set<String>,
    val bytes: Long,
    val indexedDbBytes: Long,
    val cacheStorageBytes: Long,
    val fileSystemBytes: Long,
    val otherBytes: Long,
)

internal data class SiteDetailsSnapshot(
    val storages: List<OriginStorageEntry>,
    val storedCookies: List<StoredCookie>,
)

internal class SiteDataStore(context: Context) {
    private data class HostUsage(val address: SiteDataAddress, val bytes: Long)

    private val files = SiteDataFiles(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val recentlyDeleted = HashSet<String>()

    val canClearSite: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)

    fun reportedOrigins(completed: (Map<String, Long>) -> Unit) {
        WebStorage.getInstance().getOrigins { origins ->
            val sizes = origins?.values.orEmpty().filterIsInstance<WebStorage.Origin>()
                .associate { it.origin to it.usage }
            completed(sizes)
        }
    }

    fun snapshot(reported: Map<String, Long>): List<SiteDataEntry> {
        val deleted = synchronized(recentlyDeleted) { recentlyDeleted.toSet() }
        val origins = files.originStorageBreakdowns()
            .filterKeys { it.origin !in deleted }
            .mapValuesTo(linkedMapOf()) { it.value.totalBytes }
        for ((origin, bytes) in reported) {
            val address = SiteDataAddress.parse(origin) ?: continue
            // Quota usage covers IndexedDB, Cache Storage, Service Worker, and File System.
            if (bytes > 0) {
                synchronized(recentlyDeleted) { recentlyDeleted.remove(address.origin) }
                origins[address] = maxOf(bytes, origins[address] ?: 0L)
            }
        }
        val byHost = mutableMapOf<String, HostUsage>()
        fun add(address: SiteDataAddress, bytes: Long) {
            val previous = byHost[address.host]
            byHost[address.host] = HostUsage(previous?.address ?: address, (previous?.bytes ?: 0) + bytes)
        }
        origins.entries.sortedByDescending { it.key.origin.startsWith("https://") }.forEach { (address, bytes) ->
            add(address, bytes)
        }
        for ((host, bytes) in files.cookieBytes()) {
            val address = byHost[host]?.address ?: SiteDataAddress.parse(host, allowBareHost = true) ?: continue
            add(address, bytes)
        }
        // WebView deletes by registrable domain, including all of its subdomains.
        return byHost.values.sortedBy { it.address.host }.groupBy { it.address.site }
            .map { (site, hosts) -> SiteDataEntry(site, hosts.map { it.address }, hosts.sumOf { it.bytes }) }
            .sortedBy { it.site }
    }

    fun siteDetails(
        site: String,
        knownAddresses: List<SiteDataAddress>,
        reported: Map<String, Long>,
    ): SiteDetailsSnapshot {
        val deleted = synchronized(recentlyDeleted) { recentlyDeleted.toSet() }
        val diskByOrigin = files.originStorageBreakdowns()
            .filterKeys { it.site.equals(site, ignoreCase = true) && it.origin !in deleted }
        val reportedByAddress = linkedMapOf<SiteDataAddress, Long>()
        val rawByAddress = linkedMapOf<SiteDataAddress, MutableSet<String>>()
        for ((rawOrigin, bytes) in reported) {
            val address = SiteDataAddress.parse(rawOrigin) ?: continue
            if (!address.site.equals(site, ignoreCase = true)) continue
            if (bytes > 0) {
                synchronized(recentlyDeleted) { recentlyDeleted.remove(address.origin) }
                reportedByAddress[address] = (reportedByAddress[address] ?: 0L) + bytes
                rawByAddress.getOrPut(address, ::linkedSetOf).add(rawOrigin)
            }
        }
        val allAddresses = linkedSetOf<SiteDataAddress>().apply {
            addAll(diskByOrigin.keys)
            addAll(reportedByAddress.keys)
        }
        val storages = allAddresses.mapNotNull { address ->
            val disk = diskByOrigin[address] ?: DiskOriginStorage()
            val quota = reportedByAddress[address] ?: 0L
            val total = maxOf(quota, disk.totalBytes)
            if (total <= 0L) return@mapNotNull null
            val accounted = disk.indexedDbBytes + disk.cacheStorageBytes + disk.fileSystemBytes
            val other = maxOf(disk.scriptCacheBytes, (total - accounted).coerceAtLeast(0L))
            val rawSet = linkedSetOf(address.origin, "${address.origin}/").apply {
                rawByAddress[address]?.let(::addAll)
            }
            OriginStorageEntry(
                address = address,
                rawOrigins = rawSet,
                bytes = total,
                indexedDbBytes = disk.indexedDbBytes,
                cacheStorageBytes = disk.cacheStorageBytes,
                fileSystemBytes = disk.fileSystemBytes,
                otherBytes = other,
            )
        }.sortedWith(compareByDescending<OriginStorageEntry> { it.bytes }.thenBy { it.address.origin })

        val hosts = linkedSetOf<String>().apply {
            knownAddresses.forEach { add(it.host) }
            allAddresses.forEach { add(it.host) }
        }
        val cookies = files.cookiesForSite(site, hosts)
        return SiteDetailsSnapshot(storages, cookies)
    }

    fun deleteOrigins(entries: List<OriginStorageEntry>, completed: () -> Unit) {
        if (entries.isEmpty()) {
            completed()
            return
        }
        synchronized(recentlyDeleted) {
            entries.forEach { recentlyDeleted.add(it.address.origin) }
        }
        val webStorage = WebStorage.getInstance()
        val targets = entries.flatMapTo(linkedSetOf()) { it.rawOrigins }
        targets.forEach(webStorage::deleteOrigin)
        // Queue getOrigins behind deleteOrigin on WebView's quota channel, plus brief disk settle.
        runCatching {
            webStorage.getOrigins {
                main.postDelayed(completed, 150L)
            }
        }.onFailure {
            main.postDelayed(completed, 150L)
        }
    }

    fun clearSite(site: String, completed: () -> Unit) {
        WebStorageCompat.deleteBrowsingDataForSite(WebStorage.getInstance(), site, completed)
    }

    fun clearSites(sites: List<String>, completed: (Set<String>) -> Unit) {
        val pending = ArrayDeque(sites.distinct())
        val cleared = linkedSetOf<String>()
        fun clearNext() {
            while (pending.isNotEmpty()) {
                val site = pending.removeFirst()
                try {
                    clearSite(site) {
                        cleared.add(site)
                        clearNext()
                    }
                    return
                } catch (_: IllegalArgumentException) {
                    // A rejected site should not stop the remaining selections.
                } catch (_: UnsupportedOperationException) {
                    break
                }
            }
            completed(cleared)
        }
        clearNext()
    }
}
