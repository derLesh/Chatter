package me.lesh.chatter.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.debug.AppLog

/**
 * Restarting the phone and updating Chatter both end [ChatService], and Android brings neither it
 * nor the alarm for planned messages back. This starts the service again if it was running.
 *
 * Android allows a special-use service to start from both broadcasts; the types it refuses after a
 * restart are others (https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed).
 */
class ListenAgainReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val why = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "The phone restarted"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "Chatter was updated"
            else -> return
        }
        val container = (context.applicationContext as? ChatterApp)?.container ?: return
        // Reading the stores outlasts onReceive.
        val pending = goAsync()
        container.scope.launch {
            try {
                val again = container.backgroundHealth.shouldListenAgain()
                AppLog.i(TAG, "$why, ${if (again) "listening again" else "was not listening before"}")
                // Without a reason to run, see [BackgroundUse], the service stops on its own.
                if (again && !ChatService.start(context)) {
                    container.notifier.notifyNotListening(R.string.notif_not_listening_service)
                }
                // The start of the process sets the alarm again. This waits until the planned
                // messages are read, and sends what came due while the phone was off.
                container.scheduled.sendDue()
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "ListenAgain"
    }
}
