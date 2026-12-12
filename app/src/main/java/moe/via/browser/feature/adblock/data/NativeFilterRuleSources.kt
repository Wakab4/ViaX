package moe.via.browser.feature.adblock.data

import android.content.Context
import moe.via.browser.feature.adblock.rules.FilterRule
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

internal object NativeFilterRuleSources {
    fun file(file: File, expectedDigest: String? = null, approval: (String) -> Boolean = { false }): MutableList<FilterRule> {
        if (!file.isFile) return ArrayList()
        return try {
            if (expectedDigest != null) {
                val digest = MessageDigest.getInstance("SHA-256")
                val rules = DigestInputStream(file.inputStream(), digest).bufferedReader().use { read(it) { true } }
                if (FilterProvenance.encode(digest.digest()) == expectedDigest) return rules
            }
            file.bufferedReader().use { read(it, approval) }
        } catch (error: IOException) {
            moe.via.browser.core.logging.NativeLog.warn("FilterRules", "Could not read subscription", error)
            ArrayList()
        }
    }
    fun builtin(context: Context) = context.assets.open("simple.txt").bufferedReader().use { read(it) { true } }
    private fun read(reader: BufferedReader, approval: (String) -> Boolean): MutableList<FilterRule> {
        val rules = ArrayList<FilterRule>()
        reader.forEachLine { line -> FilterRule.parse(line, approval(line))?.let(rules::add) }
        return rules
    }
    fun close(value: Closeable?) { try { value?.close() } catch (_: IOException) { } }
}
