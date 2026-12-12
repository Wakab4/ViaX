package moe.via.browser.feature.adblock.data

import android.content.Context
import moe.via.browser.feature.adblock.FilterSubscription
import moe.via.browser.feature.adblock.rules.CustomRuleFiles
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.IOException
import java.util.UUID

/** z4.a keeps one process list and writes the original subscribed.txt lines directly. */
internal class NativeFilterSubscriptionStore private constructor(context: Context) {
    val directory: File = CustomRuleFiles.file(context).parentFile!!.also { it.mkdirs() }
    private val manifest = File(directory, "subscribed.txt")
    private var loaded = false
    private var records: MutableList<FilterSubscription> = ArrayList()
    val missing: Boolean get() = manifest.isDirectory || !manifest.exists()
    fun newPath(): String = File(directory, UUID.randomUUID().toString() + ".txt").absolutePath
    @Synchronized fun all(): MutableList<FilterSubscription> {
        if (!loaded) { load(); loaded = true }
        return records.mapTo(ArrayList()) { it.copy() }
    }
    private fun load() {
        if (missing) return
        try {
            val result = ArrayList<FilterSubscription>()
            android.util.AtomicFile(manifest).openRead().bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isNotEmpty()) NativeFilterSubscriptionCodec.parse(line)?.let {
                        val target = it.filePath?.let(::File)?.canonicalFile
                        if (target == null || target.parentFile != directory.canonicalFile ||
                            target.name in setOf("custom.txt","subscribed.txt") || target.extension != "txt") it.filePath = newPath()
                        result.add(it)
                    }
                }
                records = result
            }
        } catch (error: Exception) { moe.via.browser.core.logging.NativeLog.warn("FilterSubscriptions", "Load list: ${error.javaClass.simpleName}") }
    }
    @Synchronized fun publish(items: List<FilterSubscription>): Boolean {
        if (manifest.isDirectory) return false
        val snapshot = items.mapTo(ArrayList()) { it.copy() }
        val file = android.util.AtomicFile(manifest)
        var output: FileOutputStream? = null
        return try {
            output = file.startWrite()
            val writer = BufferedWriter(OutputStreamWriter(output))
            snapshot.forEach { writer.write(NativeFilterSubscriptionCodec.encode(it)); writer.newLine() }
            writer.flush()
            file.finishWrite(output)
            records = snapshot
            loaded = true
            true
        } catch (_: IOException) { file.failWrite(output); false }
    }
    @Synchronized fun updateMetadata(item: FilterSubscription): Boolean {
        val known = all()
        val row = known.firstOrNull { it.id == item.id && it.url == item.url } ?: return false
        row.title = item.title; row.homepage = item.homepage; row.license = item.license; row.count = item.count
        return publish(known)
    }
    companion object {
        @Volatile private var instance: NativeFilterSubscriptionStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: NativeFilterSubscriptionStore(context.applicationContext).also { instance = it }
        }
    }
}
