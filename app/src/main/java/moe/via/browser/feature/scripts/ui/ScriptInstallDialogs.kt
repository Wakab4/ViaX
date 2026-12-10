package moe.via.browser.feature.scripts.ui

import moe.via.browser.R

import moe.via.browser.ui.message.BrowserMessages

import android.net.Uri
import android.view.View
import moe.via.browser.core.concurrent.BrowserExecutors
import moe.via.browser.feature.scripts.data.ScriptRepository
import moe.via.browser.feature.scripts.data.ScriptSourceLoader
import moe.via.browser.feature.scripts.model.ScriptParser
import moe.via.browser.feature.scripts.model.ScriptInstallationPrompt
import moe.via.browser.feature.scripts.model.UserScript
import moe.via.browser.feature.scripts.model.NativeAddonParser
import moe.via.browser.ui.dialog.BrowserDialog
import moe.via.browser.ui.theme.ThemedActivity
import moe.via.browser.ui.dialog.DialogScope

class ScriptInstallDialogs(private val activity: ThemedActivity, private val repository: ScriptRepository,
    private val scope: DialogScope = activity.dialogScope, private val active: () -> Boolean = { true }, private val changed: () -> Unit) {
    fun addon(payload: String) {
        BrowserExecutors.persistence.execute {
            val parsed = NativeAddonParser.parse(payload)
            activity.runOnUiThread {
                if (active() && !activity.isDestroyed && !activity.isFinishing) {
                    if (parsed == null) toast(activity.getString(R.string.ui_script_parse_failed)) else review(parsed, false)
                }
            }
        }
    }
    fun download() {
        val dialog = BrowserDialog(activity, activity.getString(R.string.ref_script_page_download))
        val input = dialog.field("", activity.getString(R.string.ref_bookmark_form_url_hint))
        scope.show(dialog.positive(activity.getString(android.R.string.ok)) {
            val value = input.text.toString().trim()
            if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) { toast(activity.getString(R.string.ref_adblock_page_invalid_url)); return@positive false }
            request(value); true
        })
    }
    fun request(url: String, page: Boolean = false, targetId: Long? = null) {
        toast(activity.getString(R.string.ui_script_parsing))
        BrowserExecutors.network.execute {
            val parsed = runCatching { ScriptParser.parse(ScriptSourceLoader.load(url).orEmpty(), url) }.getOrNull()
            activity.runOnUiThread { if (active() && !activity.isDestroyed && !activity.isFinishing) {
                if (parsed == null) toast(activity.getString(R.string.ui_script_parse_failed)) else review(parsed, page, targetId)
            } }
        }
    }
    fun review(content: String, url: String?) {
        val parsed = ScriptParser.parse(content, url)
        if (parsed == null) { toast(activity.getString(R.string.ui_script_parse_failed)); return }
        review(parsed, false)
    }
    private fun review(parsed: UserScript, page: Boolean, targetId: Long? = null) {
        BrowserExecutors.persistence.execute {
            val installed = runCatching { targetId?.let(repository::get) ?: if (page) repository.findForPageInstall(parsed.key, parsed.downloadUrl) else repository.find(parsed.key) }
            activity.runOnUiThread {
                if (active() && !activity.isDestroyed && !activity.isFinishing) installed.onSuccess { confirm(parsed, it) }.onFailure { toast(activity.getString(R.string.ui_script_parse_failed)) }
            }
        }
    }
    private fun confirm(parsed: UserScript, installed: UserScript?) {
        val prompt = ScriptInstallationPrompt.forScript(activity, parsed, installed)
        var installing = false
        val dialog = BrowserDialog(activity, prompt.title, prompt.message).negative().positive(activity.getString(android.R.string.ok)) { current ->
            if (installing) return@positive false
            installing = true
            BrowserExecutors.persistence.execute {
                val result = runCatching {
                    if (installed != null) check(repository.get(installed.id) != null) { activity.getString(R.string.ui_script_deleted) }
                    moe.via.browser.feature.scripts.data.ScriptInstaller.save(activity.applicationContext, repository, parsed, installed?.id)
                }
                activity.runOnUiThread { installing = false; if (active() && !activity.isDestroyed && !activity.isFinishing) result.onSuccess {
                    current.dismiss(); changed(); toast(activity.getString(R.string.ui_script_install_success, parsed.name))
                }.onFailure { toast(activity.getString(R.string.ui_script_install_failed, parsed.name)) } }
            }; true
        }
        scope.show(dialog)
    }
    private fun toast(value: String) = BrowserMessages.show(activity, value)
}
