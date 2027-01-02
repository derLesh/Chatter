package me.lesh.chatter.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.util.EXTRA_ACCOUNT
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_WHISPER
import me.lesh.chatter.util.EXTRA_WHISPERS_UP_TO
import me.lesh.chatter.util.EXTRA_WHISPER_USER_ID

/** Marks what a notification shows as read: the mentions of its channel, or the whispers of its person. */
class MarkReadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as? ChatterApp)?.container ?: return
        // The account the notification was for, which may not be the active one any more.
        val account = intent.getStringExtra(EXTRA_ACCOUNT) ?: return
        val channel = intent.getStringExtra(EXTRA_CHANNEL)
        val partner = intent.getStringExtra(EXTRA_WHISPER)?.let { WhisperPartner(it, intent.getStringExtra(EXTRA_WHISPER_USER_ID)) }
        if (partner == null && channel == null) return

        // Reading the inbox and saving it outlast onReceive.
        val pending = goAsync()
        container.scope.launch {
            try {
                if (partner != null) container.whispersReadInNotification(account, partner, upTo = intent.getLongExtra(EXTRA_WHISPERS_UP_TO, 0))
                else if (channel != null) container.mentionsReadInNotification(account, channel)
            } finally {
                pending.finish()
            }
        }
    }
}
