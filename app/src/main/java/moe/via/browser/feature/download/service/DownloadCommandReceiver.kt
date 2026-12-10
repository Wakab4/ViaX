package moe.via.browser.feature.download.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Notification actions can start the transfer service from the background. */
class DownloadCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (DownloadServiceCommands.accepts(action)) DownloadServiceCommands.send(context.applicationContext, action,
            intent.getLongExtra(DownloadServiceCommands.ID, 0))
    }
}
