package moe.via.browser.feature.scripts.model

import android.content.Context
import moe.via.browser.R

/** Version labels follow the reference's string comparison, including reinstall and downgrade. */
data class ScriptInstallationPrompt(val title: String, val message: String) {
    companion object {
        fun forScript(context: Context, script: UserScript, installed: UserScript?): ScriptInstallationPrompt {
            val version = script.version ?: installed?.version ?: "0.1"
            if (installed == null) return ScriptInstallationPrompt(context.getString(R.string.ui_script_install), context.getString(R.string.ui_script_install_confirm, script.name, version))
            return if (version == installed.version) ScriptInstallationPrompt(context.getString(R.string.ui_script_reinstall), context.getString(R.string.ui_script_reinstall_confirm, script.name, version))
            else ScriptInstallationPrompt(context.getString(R.string.ui_script_update), context.getString(R.string.ui_script_update_confirm, script.name, installed.version ?: "0.1", version))
        }
    }
}
