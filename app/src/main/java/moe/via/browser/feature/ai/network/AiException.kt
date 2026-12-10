package moe.via.browser.feature.ai.network

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import java.io.IOException

/** Native user-facing mappings; transport exception messages and configured keys are not exposed. */
class AiException(
    val status: Int,
    val finishReason: String? = null,
    val httpCode: Int? = null,
    val responseBody: String? = null
) : IOException(when (status) {
    101 -> AppStrings.getString(R.string.ref_ai_page_error_empty)
    102 -> AppStrings.getString(R.string.ref_ai_page_error_backend)
    103 -> AppStrings.getString(R.string.ref_ai_page_error_incomplete)
    104 -> AppStrings.getString(R.string.ref_ai_page_error_configuration)
    else -> if (httpCode != null) AppStrings.getString(
        R.string.ref_ai_page_error_http, httpCode, responseBody?.takeIf(String::isNotEmpty) ?: AppStrings.getString(R.string.ui_empty_response)
    )
        else AppStrings.getString(
        R.string.ref_ai_page_error_unknown, finishReason?.takeIf(String::isNotEmpty) ?: AppStrings.getString(R.string.ui_unknown_error)
    )
})
