package me.lesh.chatter.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.chat.TwitchAnswer
import me.lesh.chatter.chat.WhisperSender
import me.lesh.chatter.util.EXTRA_ACCOUNT
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_WHISPER
import me.lesh.chatter.util.EXTRA_WHISPER_USER_ID

/**
 * Sends what was typed into a notification's reply action: to the mention's channel, or back to the
 * person who whispered.
 *
 * The broadcast may start the process, so sending waits for login and connection (see
 * AppContainer).
 */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(ChatNotifier.KEY_REPLY)?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        val container = (context.applicationContext as? ChatterApp)?.container ?: return
        val whisperTo = intent.getStringExtra(EXTRA_WHISPER)
        val channel = intent.getStringExtra(EXTRA_CHANNEL)
        if (whisperTo == null && channel == null) return
        // The account the notification was for. Actions from older versions have none and fail
        // instead of guessing.
        val account = intent.getStringExtra(EXTRA_ACCOUNT)

        container.notificationAnswers.send(closeBroadcast = goAsync()::finish) { maxWaitMs ->
            if (whisperTo != null) {
                val userId = intent.getStringExtra(EXTRA_WHISPER_USER_ID)
                val id = WhisperSender.newId()
                val result = container.whisperFromNotification(account, whisperTo, userId, text, id, maxWaitMs)
                // Twitch refuses whispers for various reasons; its message is the only
                // explanation.
                if (result.sent) container.notifier.showWhisperSent(account, whisperTo, userId)
                else container.notifier.showWhisperFailed(account, whisperTo, userId, id, text, result.message)
            } else if (channel != null) {
                when (container.sendFromNotification(account, channel, text, maxWaitMs)) {
                    TwitchAnswer.Taken -> container.notifier.showSent(channel, text)
                    TwitchAnswer.Refused -> container.notifier.showSendFailed(channel, text)
                    TwitchAnswer.None -> container.notifier.showUnconfirmed(channel, text)
                }
            }
        }
    }
}
