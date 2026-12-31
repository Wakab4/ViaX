package moe.via.browser.feature.site.ui.data

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import moe.via.browser.R
import moe.via.browser.feature.site.data.CookieDraft
import moe.via.browser.feature.site.data.OriginStorageEntry
import moe.via.browser.feature.site.data.SiteCookieCodec
import moe.via.browser.ui.components.dp
import moe.via.browser.ui.components.surface
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.dialog.DialogScope
import moe.via.browser.ui.message.BrowserMessages
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.ui.theme.fonts.NativeTypography
import moe.via.browser.ui.theme.palette
import java.util.Date

/** A cookie row with everything needed to show, rewrite, export or expire it. */
internal data class SiteCookieView(
    val name: String,
    val value: String,
    val valueReadable: Boolean,
    val displayDomain: String,
    val host: String,
    val domainWide: Boolean,
    val path: String,
    val secure: Boolean,
    val httpOnly: Boolean,
    val partitioned: Boolean,
    val sameSite: Int,
    val expiresAt: Long?,
    val createdAt: Long?,
    val bytes: Long,
) {
    val draft get() = CookieDraft(name, value, host, domainWide, path, secure, httpOnly, sameSite, expiresAt)
    val editable get() = valueReadable && !partitioned
}

internal class SiteCookieDialogs(
    private val activity: ThemedActivity,
    private val dialogs: DialogScope,
) {
    private fun text(resource: Int, vararg args: Any) = activity.getString(resource, *args)

    fun copy(value: String) {
        activity.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(text(R.string.ui_clipboard_text), value))
        BrowserMessages.show(activity, R.string.site_data_copied)
    }

    fun expiry(cookie: SiteCookieView): String = cookie.expiresAt?.let(::formatTime) ?: text(R.string.site_data_cookie_session)

    fun cookie(cookie: SiteCookieView, edit: () -> Unit, delete: () -> Unit) {
        val form = form()
        form.addField(R.string.site_data_cookie_value,
            if (cookie.valueReadable) cookie.value.ifEmpty { " " } else text(R.string.site_data_cookie_value_encrypted),
            monospace = cookie.valueReadable, boxed = true)
        form.addField(R.string.site_data_cookie_domain, cookie.displayDomain)
        form.addField(R.string.site_data_cookie_path, cookie.path)
        form.addField(R.string.site_data_cookie_expires, expiry(cookie))
        cookie.createdAt?.let { form.addField(R.string.site_data_cookie_created, formatTime(it)) }
        val flags = buildList {
            if (cookie.secure) add("Secure")
            if (cookie.httpOnly) add("HttpOnly")
            when (cookie.sameSite) { 0 -> add("SameSite=None"); 1 -> add("SameSite=Lax"); 2 -> add("SameSite=Strict") }
            if (cookie.partitioned) add(text(R.string.site_data_partitioned_cookie))
        }
        if (flags.isNotEmpty()) form.addField(R.string.site_data_cookie_flags, flags.joinToString(" · "))
        if (cookie.bytes > 0) form.addField(R.string.site_data_cookie_size, Formatter.formatShortFileSize(activity, cookie.bytes))
        val name = cookie.name.ifEmpty { text(R.string.site_data_unnamed_cookie) }
        val dialog = BrowserDialog(activity, name).custom(scroll(form))
            .neutral(text(R.string.site_data_delete)) { delete(); true }
        if (cookie.editable) dialog.positive(text(R.string.site_data_edit)) { edit(); true }
        if (cookie.valueReadable) dialog.negative(text(R.string.site_data_copy_value)) { copy(cookie.value); true }
        else dialog.negative()
        dialogs.show(dialog)
    }

    fun edit(cookie: SiteCookieView, save: (CookieDraft) -> Unit) {
        val dialog = BrowserDialog(activity, text(R.string.site_data_edit_cookie, cookie.name))
        val value = dialog.field(cookie.value, text(R.string.site_data_cookie_value), 4)
        val session = dialog.checkbox(text(R.string.site_data_cookie_session_toggle), cookie.expiresAt == null)
        dialog.positive(text(R.string.site_data_save)) {
            val expires = if (session.isChecked) null
                else cookie.expiresAt ?: (System.currentTimeMillis() + SiteCookieCodec.IMPORT_LIFETIME_MS)
            save(cookie.draft.copy(value = value.text.toString().trim(), expiresAt = expires))
            true
        }.negative()
        dialogs.show(dialog)
    }

    fun add(defaultHost: String, import: (List<CookieDraft>) -> Unit) {
        val dialog = BrowserDialog(activity, text(R.string.site_data_add_cookie))
        val host = dialog.field(defaultHost, text(R.string.site_data_import_host))
        val content = dialog.field("", text(R.string.site_data_import_hint), 5)
        val subdomains = dialog.checkbox(text(R.string.site_data_import_subdomains), true)
        dialog.positive(text(R.string.site_data_import)) {
            val target = host.text.toString().trim().trimStart('.').removePrefix("https://").removePrefix("http://")
                .substringBefore('/').lowercase().ifEmpty { defaultHost }
            val drafts = SiteCookieCodec.parse(content.text.toString(), target, subdomains.isChecked)
            if (drafts.isEmpty()) {
                BrowserMessages.show(activity, R.string.site_data_import_invalid)
                false
            } else {
                import(drafts)
                true
            }
        }.negative()
        dialogs.show(dialog)
        content.requestFocus()
    }

    fun export(cookies: List<SiteCookieView>) {
        val readable = cookies.filter { it.valueReadable }.map { it.draft }
        if (readable.isEmpty()) {
            BrowserMessages.show(activity, R.string.site_data_no_cookies)
            return
        }
        dialogs.show(BrowserDialog(activity, text(R.string.site_data_export))
            .items(listOf(text(R.string.site_data_export_header), text(R.string.site_data_export_json))) { index ->
                copy(if (index == 0) SiteCookieCodec.requestHeader(readable) else SiteCookieCodec.json(readable))
            })
    }

    fun storage(storage: OriginStorageEntry, delete: () -> Unit) {
        val form = form()
        fun size(bytes: Long) = Formatter.formatShortFileSize(activity, bytes)
        form.addField(R.string.site_data_storage_total, size(storage.bytes))
        if (storage.indexedDbBytes > 0) form.addField(R.string.site_data_storage_indexeddb, size(storage.indexedDbBytes))
        if (storage.cacheStorageBytes > 0) form.addField(R.string.site_data_storage_cache, size(storage.cacheStorageBytes))
        if (storage.fileSystemBytes > 0) form.addField(R.string.site_data_storage_filesystem, size(storage.fileSystemBytes))
        if (storage.otherBytes > 0) form.addField(R.string.site_data_storage_service_worker, size(storage.otherBytes))
        dialogs.show(BrowserDialog(activity, storage.address.origin).custom(scroll(form))
            .neutral(text(R.string.site_data_delete)) { delete(); true }
            .negative())
    }

    private fun formatTime(time: Long): String =
        "${DateFormat.getMediumDateFormat(activity).format(Date(time))} ${DateFormat.getTimeFormat(activity).format(Date(time))}"

    private fun form() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), activity.dp(4), activity.dp(20), activity.dp(8))
    }

    private fun scroll(view: View) = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(view)
    }

    private fun LinearLayout.addField(label: Int, value: String, monospace: Boolean = false, boxed: Boolean = false) {
        addView(NativeTypography.text(activity).apply {
            setText(label)
            textSize = 12f
            setTextColor(activity.palette.secondary)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
        addView(NativeTypography.text(activity).apply {
            text = value
            textSize = if (monospace) 13f else 14f
            setTextColor(activity.palette.text)
            setTextIsSelectable(true)
            if (monospace) typeface = Typeface.MONOSPACE
            if (boxed) {
                background = activity.surface(activity.palette.input, 8)
                setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
    }
}
