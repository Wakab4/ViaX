package moe.via.browser.feature.about.document

import android.content.Context
import moe.via.browser.R
import moe.via.browser.feature.internalpages.render.GeneratedPageStyle

object AboutDocumentTexts {
    fun options(context: Context, style: GeneratedPageStyle, termsUrl: String, privacyUrl: String,
        channel: String = "viayoo"): AboutDocumentOptions = AboutDocumentOptions(
        context.getString(R.string.ref_about_document_title),
        context.getString(R.string.ref_about_document_glean),
        context.getString(R.string.settings_night_sample),
        context.getString(R.string.ref_about_document_contact),
        context.getString(R.string.ref_about_document_website),
        context.getString(R.string.ref_about_document_translate),
        context.getString(R.string.ref_about_document_terms),
        context.getString(R.string.ref_about_document_privacy),
        termsUrl, privacyUrl,
        channel != "huawei" && channel != "vivo",
        context.resources.configuration.locales[0].country == "CN",
        style
    )
}
