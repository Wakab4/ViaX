package moe.via.browser.feature.adblock.data

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import moe.via.browser.feature.adblock.FilterDefaults

/** The subscription manifest and rule files can be imported or edited. Trust is recorded privately
 * only for the bytes fetched from a bundled provider, or for commands explicitly saved in the editor. */
internal class FilterProvenance(context: Context) {
    private val data = context.applicationContext.getSharedPreferences("adblock_rule_provenance", Context.MODE_PRIVATE)
    private val approved = FilterDefaults.trustedSources(context)
    fun provider(url: String) = url in approved
    fun expected(url: String): String? = if (provider(url)) data.getString(url, null) else null
    fun received(url: String, digest: String) { if (provider(url)) data.edit().putString(url, digest).apply() }

    fun approveEditor(text: String) {
        val entries = text.lineSequence().filter(::scriptRule).map(::fingerprint).toSet()
        data.edit().putStringSet("editor", entries).apply()
    }
    fun editorApproval(): (String) -> Boolean {
        val entries = data.getStringSet("editor", emptySet()).orEmpty()
        return { line -> entries.isNotEmpty() && scriptRule(line) && fingerprint(line) in entries }
    }
    companion object {
        fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
        private fun fingerprint(text: String) = encode(MessageDigest.getInstance("SHA-256").digest(text.trim().toByteArray()))
        private fun scriptRule(line: String) = "#%#" in line || "##+js(" in line
    }
}
