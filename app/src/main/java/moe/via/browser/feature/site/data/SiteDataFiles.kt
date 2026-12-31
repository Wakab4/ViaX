package moe.via.browser.feature.site.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.webkit.CookieManager
import moe.via.browser.core.logging.NativeLog
import java.io.File
import java.io.IOException

internal data class DiskOriginStorage(
    val indexedDbBytes: Long = 0,
    val cacheStorageBytes: Long = 0,
    val fileSystemBytes: Long = 0,
    val scriptCacheBytes: Long = 0,
) {
    val totalBytes: Long
        get() = indexedDbBytes + cacheStorageBytes + fileSystemBytes + scriptCacheBytes

    operator fun plus(other: DiskOriginStorage) = DiskOriginStorage(
        indexedDbBytes = indexedDbBytes + other.indexedDbBytes,
        cacheStorageBytes = cacheStorageBytes + other.cacheStorageBytes,
        fileSystemBytes = fileSystemBytes + other.fileSystemBytes,
        scriptCacheBytes = scriptCacheBytes + other.scriptCacheBytes,
    )
}

internal data class StoredCookie(
    val hostKey: String,
    val name: String,
    val path: String,
    val secure: Boolean,
    val httpOnly: Boolean,
    val partitioned: Boolean,
    val bytes: Long,
    val value: String = "",
    /** Empty value with a non-empty encrypted column: the plaintext is not readable from disk. */
    val encrypted: Boolean = false,
    /** Unix milliseconds, or null for a session cookie. */
    val expiresAt: Long? = null,
    val createdAt: Long? = null,
    /** Chromium CookieSameSite: -1 unspecified, 0 none, 1 lax, 2 strict. */
    val sameSite: Int = -1,
) {
    val host: String get() = hostKey.trimStart('.')
}

/** Read the default WebView profile owned by the browser process. */
internal class SiteDataFiles(context: Context) {
    private val cache = context.cacheDir
    private val data = File(context.dataDir, "app_webview")
    private val profile = File(data, "Default")

    fun originStorageBreakdowns(): Map<SiteDataAddress, DiskOriginStorage> {
        val result = linkedMapOf<SiteDataAddress, DiskOriginStorage>()
        fun add(address: SiteDataAddress, delta: DiskOriginStorage) {
            if (delta.totalBytes <= 0) return
            result[address] = (result[address] ?: DiskOriginStorage()) + delta
        }
        for (root in listOf(data, profile)) {
            for (file in File(root, "IndexedDB").listFiles().orEmpty()) {
                val identifier = file.name.substringBefore(".indexeddb.", "")
                val address = indexedDbAddress(identifier) ?: continue
                val bytes = file.fileBytes()
                if (bytes > 0) add(address, DiskOriginStorage(indexedDbBytes = bytes))
            }
            val webStorageRoot = File(root, "WebStorage")
            val quotaDb = File(webStorageRoot, "QuotaManager")
            if (quotaDb.isFile) {
                for ((address, usage) in readQuotaBuckets(quotaDb, webStorageRoot)) {
                    add(address, usage)
                }
            }
        }
        return result
    }

    fun cookieBytes(): Map<String, Long> = try {
        CookieManager.getInstance().flush()
        val database = cookieDatabase()
        if (database != null) {
            withSnapshot(database, "site-cookies-") { db ->
                val now = (System.currentTimeMillis() + WINDOWS_EPOCH_OFFSET_MS) * 1000
                val query = """
                    SELECT host_key, SUM(length(CAST(name AS BLOB)) + length(CAST(value AS BLOB))
                        + length(encrypted_value) + length(CAST(path AS BLOB)) + length(CAST(host_key AS BLOB)))
                    FROM cookies
                    WHERE has_expires = 0 OR expires_utc > ?
                    GROUP BY host_key
                """.trimIndent()
                db.rawQuery(query, arrayOf(now.toString())).use { rows ->
                    buildMap {
                        while (rows.moveToNext()) {
                            val host = rows.getString(0).orEmpty().trimStart('.')
                            if (host.isNotEmpty()) put(host, (get(host) ?: 0) + rows.getLong(1))
                        }
                    }
                }
            } ?: emptyMap()
        } else emptyMap()
    } catch (error: android.database.SQLException) {
        NativeLog.warn("SiteData", "Read WebView cookie sizes", error)
        emptyMap()
    } catch (error: IOException) {
        NativeLog.warn("SiteData", "Read WebView cookie sizes", error)
        emptyMap()
    }

    fun cookiesForSite(site: String, knownHosts: Set<String>): List<StoredCookie> = try {
        CookieManager.getInstance().flush()
        val database = cookieDatabase() ?: return emptyList()
        val normalizedSite = site.lowercase()
        val normalizedHosts = knownHosts.mapTo(mutableSetOf()) { it.trimStart('.').lowercase() }
        withSnapshot(database, "site-cookie-list-") { db ->
            val columns = tableColumns(db, "cookies")
            if ("host_key" !in columns || "name" !in columns) return@withSnapshot emptyList()
            val pathExpr = if ("path" in columns) "path" else "'/'"
            val secureExpr = if ("is_secure" in columns) "is_secure" else "1"
            val httpOnlyExpr = if ("is_httponly" in columns) "is_httponly" else "0"
            val partitionExpr = if ("top_frame_site_key" in columns) "top_frame_site_key" else "''"
            val valueLen = buildList {
                add("length(CAST(name AS BLOB))")
                if ("value" in columns) add("length(CAST(value AS BLOB))")
                if ("encrypted_value" in columns) add("length(encrypted_value)")
                if ("path" in columns) add("length(CAST(path AS BLOB))")
                add("length(CAST(host_key AS BLOB))")
            }.joinToString(" + ")
            val whereClause = if ("has_expires" in columns && "expires_utc" in columns) {
                "WHERE has_expires = 0 OR expires_utc > ?"
            } else ""
            val now = (System.currentTimeMillis() + WINDOWS_EPOCH_OFFSET_MS) * 1000
            val args = if (whereClause.isEmpty()) emptyArray() else arrayOf(now.toString())
            val valueExpr = if ("value" in columns) "value" else "''"
            val encryptedExpr = if ("encrypted_value" in columns) "length(encrypted_value)" else "0"
            val hasExpiresExpr = if ("has_expires" in columns) "has_expires" else "0"
            val expiresExpr = if ("expires_utc" in columns) "expires_utc" else "0"
            val createdExpr = if ("creation_utc" in columns) "creation_utc" else "0"
            val sameSiteExpr = if ("samesite" in columns) "samesite" else "-1"
            val sql = "SELECT host_key, name, $pathExpr, $secureExpr, $httpOnlyExpr, $partitionExpr, ($valueLen), " +
                "$valueExpr, $encryptedExpr, $hasExpiresExpr, $expiresExpr, $createdExpr, $sameSiteExpr FROM cookies $whereClause"
            db.rawQuery(sql, args).use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        val hostKey = rows.getString(0).orEmpty()
                        val bareHost = hostKey.trimStart('.').lowercase()
                        if (bareHost.isEmpty()) continue
                        val matches = bareHost == normalizedSite ||
                            bareHost.endsWith(".$normalizedSite") ||
                            bareHost in normalizedHosts ||
                            SiteDataAddress.parse(bareHost, allowBareHost = true)?.site.equals(normalizedSite, ignoreCase = true)
                        if (!matches) continue
                        val name = rows.getString(1).orEmpty()
                        val path = rows.getString(2).orEmpty().ifEmpty { "/" }
                        val secure = rows.getInt(3) != 0
                        val httpOnly = rows.getInt(4) != 0
                        val topFrame = rows.getString(5).orEmpty()
                        val bytes = rows.getLong(6).coerceAtLeast(0L)
                        val value = rows.getString(7).orEmpty()
                        val encrypted = value.isEmpty() && rows.getLong(8) > 0
                        val expiresAt = if (rows.getInt(9) != 0) chromeTime(rows.getLong(10)) else null
                        add(StoredCookie(hostKey, name, path, secure, httpOnly, topFrame.isNotEmpty(), bytes,
                            value, encrypted, expiresAt, chromeTime(rows.getLong(11)), rows.getInt(12)))
                    }
                }
            }
        } ?: emptyList()
    } catch (error: android.database.SQLException) {
        NativeLog.warn("SiteData", "Read WebView site cookies", error)
        emptyList()
    } catch (error: IOException) {
        NativeLog.warn("SiteData", "Read WebView site cookies", error)
        emptyList()
    }

    private fun readQuotaBuckets(quotaDb: File, webStorageRoot: File): Map<SiteDataAddress, DiskOriginStorage> = try {
        withSnapshot(quotaDb, "site-quota-") { db ->
            val columns = tableColumns(db, "buckets")
            val keyColumn = when {
                "storage_key" in columns -> "storage_key"
                "origin" in columns -> "origin"
                else -> null
            }
            if ("id" !in columns || keyColumn == null) return@withSnapshot emptyMap()
            val hostColumn = if ("host" in columns) "host" else "''"
            db.rawQuery("SELECT id, $keyColumn, $hostColumn FROM buckets", null).use { rows ->
                val map = linkedMapOf<SiteDataAddress, DiskOriginStorage>()
                while (rows.moveToNext()) {
                    val bucketId = rows.getLong(0)
                    val storageKey = rows.getString(1).orEmpty()
                    val host = rows.getString(2).orEmpty()
                    val bucketDir = File(webStorageRoot, bucketId.toString())
                    if (!bucketDir.isDirectory) continue
                    val address = parseStorageKey(storageKey, host) ?: continue
                    val usage = readBucketDirectory(bucketDir)
                    if (usage.totalBytes > 0) {
                        map[address] = (map[address] ?: DiskOriginStorage()) + usage
                    }
                }
                map
            }
        } ?: emptyMap()
    } catch (error: android.database.SQLException) {
        NativeLog.warn("SiteData", "Read WebView quota buckets", error)
        emptyMap()
    } catch (error: IOException) {
        NativeLog.warn("SiteData", "Read WebView quota buckets", error)
        emptyMap()
    }

    private fun readBucketDirectory(bucketDir: File): DiskOriginStorage {
        var indexedDb = 0L
        var cacheStorage = 0L
        var fileSystem = 0L
        var scriptCache = 0L
        for (child in bucketDir.listFiles().orEmpty()) {
            val bytes = child.fileBytes()
            if (bytes <= 0) continue
            when (child.name) {
                "IndexedDB" -> indexedDb += bytes
                "CacheStorage" -> cacheStorage += bytes
                "FileSystem" -> fileSystem += bytes
                else -> scriptCache += bytes
            }
        }
        return DiskOriginStorage(indexedDb, cacheStorage, fileSystem, scriptCache)
    }

    private fun parseStorageKey(storageKey: String, fallbackHost: String): SiteDataAddress? {
        val candidate = storageKey.substringBefore('^').trim().trimEnd('/')
        if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
            SiteDataAddress.parse(candidate)?.let { return it }
        }
        return fallbackHost.takeIf(String::isNotBlank)?.let { SiteDataAddress.parse(it, allowBareHost = true) }
    }

    private fun cookieDatabase(): File? =
        File(profile, "Cookies").takeIf(File::isFile) ?: File(data, "Cookies").takeIf(File::isFile)

    private fun <T> withSnapshot(database: File, prefix: String, reader: (SQLiteDatabase) -> T): T? {
        // Android and WebView use separate SQLite libraries. Query a private temporary copy
        // so the framework connection never acquires or releases locks on WebView's database.
        val snapshot = File.createTempFile(prefix, ".db", cache)
        try {
            val journal = File("${database.path}-journal")
            val wal = File("${database.path}-wal")
            val modified = database.lastModified()
            val walModified = wal.lastModified()
            if (journal.length() > 0) return null
            database.copyTo(snapshot, overwrite = true)
            if (wal.isFile) wal.copyTo(File("${snapshot.path}-wal"), overwrite = true)
            if (journal.length() > 0 || database.lastModified() != modified || wal.lastModified() != walModified) {
                return null
            }
            return SQLiteDatabase.openDatabase(
                snapshot.path,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use(reader)
        } finally {
            SQLiteDatabase.deleteDatabase(snapshot)
        }
    }

    private fun tableColumns(db: SQLiteDatabase, table: String): Set<String> =
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1).orEmpty())
            }
        }

    private fun indexedDbAddress(identifier: String): SiteDataAddress? {
        val scheme = identifier.substringBefore('_')
        if (scheme != "https" && scheme != "http") return null
        val hostAndPort = identifier.substringAfter('_')
        val port = hostAndPort.substringAfterLast('_', "").toIntOrNull() ?: return null
        val encodedHost = hostAndPort.substringBeforeLast('_')
        if (encodedHost.isEmpty()) return null
        val host = if (encodedHost.startsWith('[')) encodedHost.replace('_', ':') else encodedHost
        return SiteDataAddress.parse("$scheme://$host" + if (port == 0) "" else ":$port")
    }

    private fun File.fileBytes(): Long = walkTopDown().sumOf { if (it.isFile) it.length() else 0L }

    /** Chromium stores microseconds since 1601-01-01. */
    private fun chromeTime(value: Long): Long? = if (value <= 0L) null else value / 1000 - WINDOWS_EPOCH_OFFSET_MS

    private companion object {
        const val WINDOWS_EPOCH_OFFSET_MS = 11_644_473_600_000L
    }
}
