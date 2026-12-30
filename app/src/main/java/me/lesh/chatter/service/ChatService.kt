package me.lesh.chatter.service

import android.app.ActivityManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.util.AppIcon

/**
 * Keeps the process and the chat WebSocket alive in the background so mentions arrive in real time.
 * Besides its notification it does nothing; the idle socket costs little battery. Without channels
 * in the list it may run for live alerts alone, see [BackgroundUse].
 */
class ChatService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** False when Android did not let the service start. */
    private var listening = false

    private val notificationLock = Any()

    /** Guarded by [notificationLock]. */
    private var stopped = false

    private val container get() = (application as ChatterApp).container

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        try {
            val notification = buildNotification(getString(R.string.notif_connecting))
            // The special-use type exists since Android 14; Android 13 takes the service without a
            // type.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Starting from the background is not always allowed (e.g. sticky restart). The
            // notification is the only way the user learns that mentions stopped.
            AppLog.w(TAG, "Could not listen in the background", e)
            container.notifier.notifyNotListening(R.string.notif_not_listening_service)
            stopSelf()
            return
        }

        AppLog.i(TAG, "Listening in the background")
        container.notifier.clearNotListening()
        listening = true
        container.backgroundHealth.setListening(true)

        // With the app in front, a notification would cover what the user is reading; they get a
        // vibration and the unread counts instead.
        val appInFront = container.chat.windows.anyVisible
        // Off the main thread, like the others below: showing a notification or vibrating takes several
        // calls into the system.
        scope.launch(Dispatchers.Default) {
            container.chat.mentionEvents.inBursts(MENTION_BURST_MS).collect { burst ->
                burst.filterNot(container.chat::isAnsweredElsewhere).groupBy { it.item.channel to it.owner }.forEach { (key, mentions) ->
                    val (channel, owner) = key
                    if (appInFront.value) container.notifier.buzz(ChatNotifier.mentionChannelId(channel))
                    else if (owner != null) container.notifier.notify(mentions, owner, alreadySeen = { appInFront.value || container.chat.isAnsweredElsewhere(it) })
                }
            }
        }
        scope.launch(Dispatchers.Default) {
            container.whisperInbox.arrivals.collect {
                if (appInFront.value) container.notifier.buzz(ChatNotifier.CHANNEL_WHISPERS)
                else container.notifier.notifyWhisper(it)
            }
        }
        scope.launch(Dispatchers.Default) {
            // A moment later, so changes in a row are looked at once: a whisper and its emotes from
            // IRC, or a whisper and its own notification, which comes first and with its sound.
            container.whisperInbox.activeConversations.debounce(WHISPER_REFRESH_DELAY_MS).collect { (owner, conversations) ->
                container.notifier.refreshWhispers()
                if (owner != null) container.notifier.keepWhisperShortcuts(owner, conversations)
            }
        }
        scope.launch(Dispatchers.Default) { container.backgroundUse.collectLatest(::runFor) }
    }

    private var lastUse: BackgroundUse? = null

    private suspend fun runFor(use: BackgroundUse?) {
        val previous = lastUse
        lastUse = use
        when (use) {
            BackgroundUse.Chat -> {
                // Opening the app has connected already; a start without it must not undo a Disconnect.
                container.connectUnlessClosedByUser()
                // A new launcher icon needs the notification again, which opens the app through the icon.
                combine(container.channels.savedChannels.filterNotNull(), container.irc.state, container.appIcons.current, ::Triple)
                    .distinctUntilChanged()
                    .collect { (channels, state, _) -> updateNotification(buildNotification(connectionText(channels.size, state))) }
            }
            BackgroundUse.LiveChecks -> coroutineScope {
                launch { container.appIcons.current.collect { updateNotification(buildNotification(getString(R.string.notif_live_alerts))) } }
                container.chat.windows.anyVisible.collectLatest { onScreen -> if (!onScreen) checkLiveOnly() }
            }
            null -> {
                // Logout closes the socket itself; running out of channels does not.
                if (previous != BackgroundUse.LiveChecks && container.channels.savedChannels.value?.isEmpty() == true) container.disconnect()
                stopSelf()
            }
        }
    }

    /** With no chat to read, the connection stays closed until the app is opened, which connects again. */
    private suspend fun checkLiveOnly(): Unit = coroutineScope {
        launch { wakeForLiveChecks(this@ChatService, container.liveAlerts) }
        // Whatever opens it meanwhile, such as the login being read after a restart of the phone.
        container.irc.state.collect { state ->
            if (state != ConnectionState.Disconnected && !container.chat.windows.anyVisible.value) container.disconnect()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            AppLog.i(TAG, "Disconnect tapped in the notification")
            container.closeByUser()
            closeWindows()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /**
     * Swiped out of the recent apps: with [me.lesh.chatter.settings.Settings.closeWithApp] the
     * connection ends with the app. Not while a bubble is on screen, which still reads the chat, and
     * not when Android removes the app because its launcher icon changed.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val iconChanged = AppIcon.isReplaced(this, rootIntent?.component)
        if (container.settings.settings.value.closeWithApp && !container.chat.windows.bubbleVisible && !iconChanged) {
            AppLog.i(TAG, "Swiped away, closing with the app")
            container.closeByUser()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Disconnecting quits Chatter: an open chat would only show "Not connected", and opening the
     * app again connects anew. Bubbles are tasks of their own and close as well.
     */
    private fun closeWindows() {
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
    }

    override fun onDestroy() {
        AppLog.i(TAG, "Stopped listening in the background")
        // Without the service Android may end the process next, and up to ten minutes of statistics,
        // a minute of mentions and a second of whispers are not saved yet.
        container.stats.saveNow()
        container.inbox.saveNow()
        container.whisperInbox.saveNow()
        // Stopped on purpose: later process ends cost no mentions. A service that could not start
        // was not, so the next restart of the phone tries again.
        if (listening) container.backgroundHealth.setListening(false)
        scope.cancel()
        // An update on its way on another thread would leave a notification nothing takes away.
        synchronized(notificationLock) { stopped = true }
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun updateNotification(n: Notification) = synchronized(notificationLock) {
        if (stopped) return@synchronized
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
            // Without notification permission the service keeps running.
        }
    }

    private fun connectionText(channelCount: Int, state: ConnectionState): String = when (state) {
        ConnectionState.Connected -> resources.getQuantityString(R.plurals.notif_connected, channelCount, channelCount)
        ConnectionState.WaitingForNetwork -> getString(R.string.notif_waiting_network)
        else -> getString(R.string.notif_connecting)
    }

    private fun buildNotification(text: String): Notification {
        val disconnect = PendingIntent.getService(
            this,
            1,
            Intent(this, ChatService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, ChatNotifier.CHANNEL_CONNECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(ChatNotifier.openChannelIntent(this, null))
            .addAction(0, getString(R.string.notif_disconnect), disconnect)
            .build()
    }

    companion object {
        private const val TAG = "ChatService"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT = "me.lesh.chatter.DISCONNECT"

        /** At most one notification update and one vibration per channel this often. */
        private const val MENTION_BURST_MS = 1_000L

        private const val WHISPER_REFRESH_DELAY_MS = 300L

        /**
         * False when Android refused. It only allows this while the app is in the foreground, and
         * for a moment after the broadcasts [ListenAgainReceiver] gets.
         */
        fun start(context: Context): Boolean =
            try {
                ContextCompat.startForegroundService(context, Intent(context, ChatService::class.java))
                true
            } catch (e: Exception) {
                AppLog.w(TAG, "Could not start service: ${e.message}")
                false
            }
    }
}
