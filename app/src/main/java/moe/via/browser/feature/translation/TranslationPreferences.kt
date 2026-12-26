package moe.via.browser.feature.translation

import android.content.Context
import android.net.Uri
import android.os.LocaleList
import java.util.Locale

/** The GP build's regional branch depends on the device country and selected search engine. */
class TranslationPreferences(context: Context) {
    private val values = context.applicationContext.getSharedPreferences("browser", android.content.Context.MODE_PRIVATE)
    var pageTarget: String
        get() = values.getString("pagetranslationlanguage", if (deviceLocaleTag in setOf("zh-TW", "zh-HK")) "zh-TW"
            else deviceLocaleTag.substringBefore('-')).orEmpty()
        set(value) { values.edit().putString("pagetranslationlanguage", value).apply() }
    var bilingual: Boolean
        get() = values.getBoolean("pagetranslationbilingual", false)
        set(value) { values.edit().putBoolean("pagetranslationbilingual", value).apply() }
    var pageProvider: Int
        get() = values.getInt("pagetranslationprovider", if (showRegionalProviders) 0 else 1).coerceIn(0, 1)
        set(value) { values.edit().putInt("pagetranslationprovider", value.coerceIn(0, 1)).apply() }
    fun automatic(url: String) = host(url)?.let { it in values.getStringSet("pagetranslationhosts", emptySet()).orEmpty() } == true
    fun automatic(url: String, enabled: Boolean) {
        val host = host(url) ?: return
        val hosts = values.getStringSet("pagetranslationhosts", emptySet()).orEmpty().toMutableSet()
        if (enabled) hosts.add(host) else hosts.remove(host)
        values.edit().putStringSet("pagetranslationhosts", hosts).apply()
    }
    private fun host(url: String) = Uri.parse(url).host?.lowercase(Locale.ROOT)
    val resourceLocale: Locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    val deviceLocaleTag: String get() = localeTag(LocaleList.getAdjustedDefault()[0] ?: Locale.getDefault())
    val showRegionalProviders: Boolean get() = Locale.getDefault().country.equals("CN", true)
    fun useEdgeByDefault(searchEngineId: Int) = showRegionalProviders && searchEngineId != -1

    companion object {
        fun languageCode(language: String): String = when (language) {
            "in" -> "id"; "iw" -> "he"; "ji" -> "yi"; "jw" -> "jv"; "tl" -> "fil"
            else -> language
        }

        fun localeTag(locale: Locale): String {
            val language = languageCode(locale.language)
            if (language == "no" && locale.country == "NO" && locale.variant == "NY") return "nn-NO"
            return language + locale.country.takeIf(String::isNotEmpty)?.let { "-$it" }.orEmpty()
        }
    }
}
