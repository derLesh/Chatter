package me.lesh.chatter.service

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelIdentity
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.MentionEvent
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.chatterName
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.bubble.BubbleActivity
import me.lesh.chatter.util.ChannelIcons
import me.lesh.chatter.util.EXTRA_ACCOUNT
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_INBOX_TAB
import me.lesh.chatter.util.EXTRA_LIVE_CHANNEL
import me.lesh.chatter.util.EXTRA_MESSAGE
import me.lesh.chatter.util.EXTRA_WHISPER
import me.lesh.chatter.util.EXTRA_WHISPER_LOGIN
import me.lesh.chatter.util.EXTRA_WHISPERS_UP_TO
import me.lesh.chatter.util.EXTRA_WHISPER_USER_ID
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import me.lesh.chatter.util.appLaunchIntent
import me.lesh.chatter.util.channelShortcut
import me.lesh.chatter.util.channelShortcutId
import me.lesh.chatter.util.isWhisperShortcut
import me.lesh.chatter.util.longDay
import me.lesh.chatter.util.moveShortcutsToLauncherIcon
import me.lesh.chatter.util.runCatchingCancellable
import me.lesh.chatter.util.whisperShortcut
import me.lesh.chatter.util.whisperShortcutId
import java.util.concurrent.ConcurrentHashMap
import android.provider.Settings.System as SystemSettings

/**
 * Notifications: one per channel for mentions, one per person for whispers.
 *
 * A mention notification is a conversation with a long-lived shortcut for its channel, so Android
 * shows it in the conversation section and can float it as a bubble. A whisper notification is a
 * conversation too, with a shortcut for the person ranked after the channels. It leaves the app's
 * shortcuts with its notification but stays cached with Android, which keeps the person's
 * conversation settings, until the conversation is deleted. Whispers have no bubble: there is no
 * whisper screen for one yet. A whisper notification shows what the inbox keeps; see
 * [notifyWhisper].
 */
class ChatNotifier(
    private val context: Context,
    private val channels: ChannelRepository,
    private val helix: HelixApi,
    private val settings: StateFlow<Settings>,
    private val icons: ChannelIcons,
    /** True while saving data; see [me.lesh.chatter.net.DataSaving]. */
    private val saveData: StateFlow<Boolean>,
    /** The nickname the user gave a login, if any. */
    private val nicknameOf: (String?) -> String?,
    /** See [me.lesh.chatter.chat.WhisperInboxRepository.whispersWith]. */
    private val whispersWith: suspend (owner: String, partner: WhisperPartner) -> List<InboxWhisper>,
    /**
     * The active account's user id, read from the login itself rather than a flow derived from it,
     * which lags behind an account switch.
     */
    private val activeAccount: () -> String?,
    private val scope: CoroutineScope,
    /**
     * Conversations are posted and cleared one after the other here, never on the main thread: each
     * takes several calls into the system.
     */
    private val worker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : LiveNotifications {
    private val manager = NotificationManagerCompat.from(context)
    private val nm = context.getSystemService(NotificationManager::class.java)

    // Touched only on `worker`, down to `jumpTargets`

    private val recent = HashMap<String, ArrayDeque<ChatItem>>()
    /**
     * The name and picture each channel's conversation was last set up with; setting it up again
     * is two calls into the system for nothing.
     */
    private val conversations = HashMap<String, Pair<String, IconCompat>>()
    /** The newest mention in each channel's notification, by id; a tap scrolls to it. */
    private val jumpTargets = HashMap<String, String>()

    /** Twitch avatars of chatters in the notifications, by lowercase login. */
    private val senderIcons = ConcurrentHashMap<String, IconCompat>()

    /** Keeps a whisper notification's update from crossing another's read of the inbox. */
    private val whisperLock = Mutex()

    /**
     * The whisper shortcuts the app has published, so a refresh need not ask the system for them;
     * null until read from the system once, since they outlive the process.
     */
    @Volatile
    private var whisperShortcuts: MutableSet<String>? = null

    /** The name and picture each whisper shortcut was pushed with; pushing it unchanged is a call into the system for nothing. */
    private val whisperShortcutLooks = ConcurrentHashMap<String, Pair<String, IconCompat?>>()

    /** The account and shortcuts [keepWhisperShortcuts] last kept, so it only looks again once a conversation is gone. */
    @Volatile
    private var keptWhisperShortcuts: Pair<String, Set<String>>? = null

    /**
     * Conversations whose new whisper is being announced, as "owner/login". A refresh leaves their
     * notification to that, so it is posted once, with its sound.
     */
    private val announcing = ConcurrentHashMap.newKeySet<String>()

    fun createChannels() {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CONNECTION, context.getString(R.string.notif_channel_connection), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
        )
        nm.createNotificationChannelGroup(
            NotificationChannelGroup(GROUP_MENTIONS, context.getString(R.string.notif_channel_mentions)),
        )
        // Whispers come from anyone, so they share one channel.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WHISPERS, context.getString(R.string.whispers), NotificationManager.IMPORTANCE_HIGH),
        )
        // Its own channel, so going live can be silenced without silencing mentions.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_LIVE, context.getString(R.string.notif_channel_live), NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROBLEMS, context.getString(R.string.notif_channel_problems), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    /**
     * One notification channel per Twitch channel, so sound and vibration can be set per streamer.
     * Creating an existing channel only renames it and keeps the user's settings.
     */
    fun syncChannels(channels: List<ChannelIdentity>) {
        channels.forEach { ensureChannel(it.login, it.name) }
        val wanted = channels.mapTo(HashSet()) { mentionChannelId(it.login) }
        // Removes channels of streamers no longer in the list. Conversation channels are kept:
        // Android creates those in the same group when the user customises a single chat.
        nm.notificationChannels
            .filter { it.conversationId == null && it.group == GROUP_MENTIONS && it.id !in wanted }
            .forEach { nm.deleteNotificationChannel(it.id) }
    }

    private fun ensureChannel(login: String, name: String) {
        nm.createNotificationChannel(
            NotificationChannel(mentionChannelId(login), name, NotificationManager.IMPORTANCE_HIGH).apply {
                group = GROUP_MENTIONS
                setAllowBubbles(true)
            },
        )
    }

    /**
     * Tells the user that Chatter stopped listening, and why: the background connection could not
     * start, or the login expired. Otherwise mentions would just stop without any sign.
     */
    fun notifyNotListening(reason: Int) {
        AppLog.w(TAG, "Telling the user mentions stopped")
        notifyProblem(NOT_LISTENING_ID, context.getString(R.string.notif_not_listening), context.getString(reason))
    }

    /** The login of [ended] is over and [active] took over, so messages now go out under that name. */
    fun notifyLoginEnded(ended: String, active: String) = notifyProblem(
        LOGIN_ENDED_ID,
        context.getString(R.string.login_ended_title, ended),
        context.getString(R.string.notif_login_ended, active),
    )

    fun clearLoginEnded() = manager.cancel(LOGIN_ENDED_ID)

    /**
     * The login of the account [userId], shown as [name], ends at [endsAt] in epoch milliseconds and
     * cannot renew itself. False if notifications are off.
     */
    fun notifyLoginEnding(userId: String, name: String, endsAt: Long): Boolean = notifyProblem(
        LOGIN_ENDING_ID,
        context.getString(R.string.login_ending_title, name),
        context.getString(R.string.notif_login_ending, longDay(context, endsAt)),
        tag = userId,
    )

    /** Removes the reminders of all accounts but [userIds]. */
    fun keepLoginEnding(userIds: Set<String>) {
        runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .filter { it.id == LOGIN_ENDING_ID && it.tag !in userIds }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    /** False if notifications are off. */
    private fun notifyProblem(id: Int, title: String, text: String, tag: String? = null): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        val notification = NotificationCompat.Builder(context, CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(openChannelIntent(context, null))
            .build()
        return tryToPost(tag, id, notification)
    }

    /** False if it could not: the permission can be revoked in the meantime. */
    private fun tryToPost(tag: String?, id: Int, notification: Notification): Boolean = try {
        manager.notify(tag, id, notification)
        true
    } catch (e: SecurityException) {
        false
    }

    /** [stream] went live: its title and category, and a tap opens its chat. */
    override suspend fun notifyLive(stream: HelixStream) {
        AppLog.d(TAG, "Live notification for ${AppLog.channel(stream.userLogin)}")
        if (!manager.areNotificationsEnabled()) return
        val title = context.getString(R.string.notif_live_title, stream.userName.ifEmpty { stream.userLogin })
        val notification = NotificationCompat.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_notification)
            // Only channels in the list have a known picture; the app icon would add nothing.
            .setLargeIcon(if (stream.userLogin in channels.info.value) icons.channel(stream.userLogin).toIcon(context) else null)
            .setContentTitle(title)
            .setContentText(stream.title)
            .setSubText(stream.gameName.ifEmpty { null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(stream.title))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(openLiveIntent(context, stream.userLogin))
            .build()
        val tag = LIVE_TAG_PREFIX + stream.userLogin
        withContext(worker) {
            makeRoom(LIVE_NOTIFICATION_ID, tag)
            tryToPost(tag, LIVE_NOTIFICATION_ID, notification)
        }
    }

    override suspend fun shownLive(): Set<String> = withContext(worker) {
        runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .filter { it.id == LIVE_NOTIFICATION_ID }
            .mapNotNullTo(HashSet()) { it.tag?.removePrefix(LIVE_TAG_PREFIX) }
    }

    override suspend fun clearLive(logins: Collection<String>) = withContext(worker) {
        logins.forEach { manager.cancel(LIVE_TAG_PREFIX + it, LIVE_NOTIFICATION_ID) }
    }

    /** Before posting [id] with [tag]; see [NotificationRoom]. On [worker] only. */
    private fun makeRoom(id: Int, tag: String) {
        val shown = runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .map { NotificationRoom.Shown(it.id, it.tag, kindOf(it), it.postTime) }
        val kind = if (id == LIVE_NOTIFICATION_ID) NotificationRoom.Kind.Live else NotificationRoom.Kind.Conversation
        val removed = NotificationRoom.toRemove(shown, kind, id, tag)
        if (removed.isEmpty()) return
        AppLog.d(TAG, "Removing the oldest ${removed.size} of ${shown.size} notifications")
        removed.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun kindOf(shown: StatusBarNotification): NotificationRoom.Kind = when {
        shown.id == LIVE_NOTIFICATION_ID -> NotificationRoom.Kind.Live
        // Removing it would close the bubble.
        shown.notification.flags and Notification.FLAG_BUBBLE != 0 -> NotificationRoom.Kind.Other
        shown.id == MENTION_NOTIFICATION_ID || shown.id == WHISPER_NOTIFICATION_ID -> NotificationRoom.Kind.Conversation
        else -> NotificationRoom.Kind.Other
    }

    fun clearNotListening() = manager.cancel(NOT_LISTENING_ID)

    /**
     * Loads the pictures and posts [mentions], all in one channel, as one update, without those that
     * are [alreadySeen] once the pictures are there.
     */
    suspend fun notify(mentions: List<MentionEvent>, owner: String, alreadySeen: (MentionEvent) -> Boolean) {
        if (mentions.isEmpty()) return
        val items = mentions.map { it.item }
        if (!manager.areNotificationsEnabled()) {
            AppLog.d(TAG, "${items.size} mention(s) not shown: notifications are blocked")
            return
        }
        AppLog.d(TAG, "Showing ${items.size} mention(s) in ${AppLog.channel(items.first().channel)}")
        val icon = icons.channel(items.first().channel)
        // Fills the cache for these chatters; older lines use what is cached.
        loadSenderIcons(items.mapNotNull { it.login })
        withContext(worker) {
            // The pictures take a moment, and a switch in the meantime would answer as the other
            // account. Checked here, so [clearConversations] comes either before or after all of it.
            if (activeAccount() != owner) {
                AppLog.d(TAG, "${items.size} mention(s) not shown: the account changed")
                return@withContext
            }
            val unseen = mentions.filterNot(alreadySeen).map { it.item }
            if (unseen.size < items.size) AppLog.d(TAG, "${items.size - unseen.size} mention(s) not shown: already seen")
            if (unseen.isNotEmpty()) post(unseen, icon, account = owner, alert = true)
        }
    }

    /**
     * What a mention or whisper gets while Chatter is on screen: a short vibration instead of a
     * banner over the chat.
     *
     * It respects the user's choices for that notification: no vibration for a silenced channel, on
     * a silent phone or in Do Not Disturb. [buzzUsage] says which of Android's vibration switches
     * applies.
     */
    fun buzz(channelId: String) {
        AppLog.d(TAG, "Mention while on screen: a short vibration")
        if (!manager.areNotificationsEnabled()) return
        val channel = nm.getNotificationChannel(channelId)
        if ((channel?.importance ?: NotificationManager.IMPORTANCE_HIGH) < NotificationManager.IMPORTANCE_DEFAULT) return
        // Turning off the whole group leaves the importance of its channels as it was.
        if (channel?.group?.let(nm::getNotificationChannelGroup)?.isBlocked == true) return
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
        if (context.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_SILENT) return
        val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK),
            VibrationAttributes.createForUsage(buzzUsage(::touchVibrationSetting, ::notificationVibrationSetting)),
        )
    }

    // Deprecated because Android applies the switch by itself, but nothing else tells whether it will
    // drop a vibration. Android's settings keep it in step with the strength of touch vibration.
    @Suppress("DEPRECATION")
    private fun touchVibrationSetting() =
        SystemSettings.getInt(context.contentResolver, SystemSettings.HAPTIC_FEEDBACK_ENABLED, 1)

    // The strength set in Android's settings, 0 for off. The SDK hides the name, but Android marks it as
    // readable for apps. Missing until someone changes it.
    private fun notificationVibrationSetting() =
        SystemSettings.getInt(context.contentResolver, "notification_vibration_intensity", 1)

    /** Shows a message sent from the notification in that conversation. */
    suspend fun showSent(channel: String, text: String) = postLines(ownLine(channel, text))

    /** Shows in the conversation that [text] was not sent. Nothing else keeps it: the keyboard is gone by then. */
    suspend fun showSendFailed(channel: String, text: String) =
        postLines(ownLine(channel, text), failedLine(channel, R.string.notif_reply_failed))

    /** Shows in the conversation that [text] went out, but may not have arrived. */
    suspend fun showUnconfirmed(channel: String, text: String) =
        postLines(ownLine(channel, text), failedLine(channel, R.string.chat_not_confirmed))

    /** Shows in the conversation that a message planned for later did not go out. */
    suspend fun showScheduledFailed(channel: String) = postLines(failedLine(channel, R.string.notif_scheduled_failed))

    private fun ownLine(channel: String, text: String) = ChatItem(
        id = "notification-reply-${System.nanoTime()}",
        channel = channel,
        kind = MessageKind.Chat,
        timestamp = System.currentTimeMillis(),
        text = text,
        isOwn = true,
    )

    private fun failedLine(channel: String, why: Int) = ChatItem(
        id = "notification-failed-${System.nanoTime()}",
        channel = channel,
        kind = MessageKind.Notice,
        timestamp = System.currentTimeMillis(),
        text = context.getString(why),
        displayName = context.getString(R.string.app_name),
    )

    /** Lines of one channel. */
    private suspend fun postLines(vararg items: ChatItem) {
        if (!manager.areNotificationsEnabled()) return
        val icon = icons.channel(items.first().channel)
        withContext(worker) { post(items.asList(), icon, account = activeAccount(), alert = false) }
    }

    /**
     * [items] are lines of one channel. A reply goes out as [account]. Without [alert] an update
     * makes no sound: Android plays it again for every update that does not say otherwise. On
     * [worker] only, like [show].
     */
    private fun post(items: List<ChatItem>, icon: IconCompat, account: String?, alert: Boolean) {
        val item = items.last()
        // An answer that was still on its way when the notification went must not bring it back.
        if (items.all { it.isOwn } && !isShown(item.channel)) return
        val lines = recent.getOrPut(item.channel) { ArrayDeque() }
        lines.addAll(items)
        // A mention missed while the connection was down can come after newer ones. Otherwise the
        // order stays: the user's answers are timed by the phone, whose clock may be off.
        if (items.any { it.historical }) lines.sortBy { it.timestamp }
        lines.lastOrNull { it.isMention }?.let { jumpTargets[item.channel] = it.id }
        while (lines.size > 6) lines.removeFirst()
        show(item.channel, lines, icon, account, alert)
    }

    private fun show(channel: String, lines: List<ChatItem>, icon: IconCompat, account: String?, alert: Boolean) {
        val jumpTo = jumpTargets[channel]
        val shortcutId = setUpConversation(channel, channelName(channel), icon)
        val me = Person.Builder().setName(context.getString(R.string.notif_me)).build()
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle("#$channel")
            .setGroupConversation(true)
        lines.forEach { m ->
            // MessagingStyle reads a null person as the user.
            val from = if (m.isOwn) null else Person.Builder()
                .setName(chatterName(m.displayName, m.login, settings.value.nameStyle, nicknameOf(m.login)).ifEmpty { "?" })
                .setKey(m.login)
                .setIcon(m.login?.let(::senderIcon))
                .build()
            style.addMessage(m.textOrNotice, m.timestamp, from)
        }

        val notification = NotificationCompat.Builder(context, mentionChannelId(channel))
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP)
            .setAutoCancel(true)
            .setShortcutId(shortcutId)
            .setLocusId(LocusIdCompat(shortcutId))
            .setContentIntent(openChannelIntent(context, channel, jumpTo))
            .addAction(mentionReplyAction(channel, account))
            .apply {
                // A guest has no inbox.
                if (account != null) addAction(
                    markReadAction(contentUri("mentions-read", channel)) { putExtra(EXTRA_CHANNEL, channel).putExtra(EXTRA_ACCOUNT, account) },
                )
            }
            .setOnlyAlertOnce(!alert)
            .apply { if (settings.value.bubbles) setBubbleMetadata(bubbleMetadata(channel, icon, jumpTo)) }
            .build()
        makeRoom(MENTION_NOTIFICATION_ID, mentionTag(channel))
        tryToPost(mentionTag(channel), MENTION_NOTIFICATION_ID, notification)
    }

    /**
     * Removes a channel's notification once the user looks at it, a moment after the call, and with
     * it the bubble. [unlessBubble] is for a bubble that is not running: Android ended it, holds
     * the text written there, and would delete it with the bubble.
     */
    fun clear(channel: String, unlessBubble: Boolean = false): Job =
        scope.launch(worker) { if (!unlessBubble || !hasBubble(channel)) clearNow(channel) }

    private fun hasBubble(channel: String): Boolean = runCatching {
        context.getSystemService(ActivityManager::class.java).appTasks.any { task ->
            val bubble = task.taskInfo?.takeIf { it.numActivities > 0 }?.baseIntent
            bubble?.component?.className == BubbleActivity::class.java.name && bubble.data == bubbleUri(channel)
        }
    }.getOrDefault(false)

    /**
     * Removes the notification of a [channel] whose mentions were answered on another device. That
     * something was not sent is told nowhere else, so with such a line only the mentions go. With a
     * bubble it stays as it is: removing it would delete the text written there, and posting it
     * again would make Android announce it again.
     */
    fun clearAnswered(channel: String) {
        scope.launch(worker) {
            if (hasBubble(channel)) return@launch
            val left = notSentLines(recent[channel].orEmpty())
            val icon = conversations[channel]?.second
            if (left.isEmpty() || icon == null || !isShown(channel)) return@launch clearNow(channel)
            jumpTargets.remove(channel)
            recent[channel] = ArrayDeque(left)
            show(channel, left, icon, activeAccount(), alert = false)
        }
    }

    private fun isShown(channel: String): Boolean =
        runCatching { nm.activeNotifications }.getOrDefault(emptyArray()).any { it.tag == mentionTag(channel) }

    private fun clearNow(channel: String) {
        recent.remove(channel)
        jumpTargets.remove(channel)
        manager.cancel(mentionTag(channel), MENTION_NOTIFICATION_ID)
    }

    private fun channelName(channel: String): String = channels.info.value[channel]?.displayName ?: channel

    private fun senderIcon(login: String): IconCompat? =
        if (settings.value.senderAvatars) senderIcons[login.lowercase()] else null

    /**
     * The senders' Twitch avatars, looked up once per chatter, all new ones in one request. Costs a
     * download per new name, so it is a setting and skipped while saving data, which still shows
     * the cached ones.
     */
    private suspend fun loadSenderIcons(logins: List<String>) {
        if (!settings.value.senderAvatars || saveData.value) return
        val missing = logins.map { it.lowercase() }.distinct().filterNot(senderIcons::containsKey).take(MAX_SENDER_ICONS)
        if (missing.isEmpty()) return
        val users = runCatchingCancellable { helix.users(missing) }.getOrNull() ?: return
        coroutineScope {
            users.forEach { user ->
                val url = user.profileImageUrl.ifEmpty { null } ?: return@forEach
                launch {
                    icons.load(url)?.let {
                        // Mentions keep coming from new people; the cache must not grow without bound.
                        if (senderIcons.size >= MAX_SENDER_ICONS) senderIcons.clear()
                        senderIcons[user.login.lowercase()] = it
                    }
                }
            }
        }
    }

    // Whispers
    //
    // A whisper notification is built from the inbox, so it holds what arrived before the app
    // restarted and the answers written in the app. Who has one up, and as which account, is kept
    // in the notification's own extras.

    /** Posts the conversation with [whisper]'s sender with a sound; the inbox keeps it already. */
    suspend fun notifyWhisper(whisper: InboxWhisper) {
        AppLog.d(TAG, "Whisper notification")
        val owner = whisper.owner ?: return
        if (!manager.areNotificationsEnabled()) return
        val announced = "$owner/${whisper.login.lowercase()}"
        announcing += announced
        try {
            // Fills the cache for this sender; older lines use what is cached.
            loadSenderIcons(listOf(whisper.login))
            postWhisper(owner, WhisperPartner(whisper.login.lowercase(), whisper.userId), alert = true)
        } finally {
            announcing -= announced
        }
    }

    /** Shows an answer [account] sent from the notification; the inbox keeps it already. */
    suspend fun showWhisperSent(account: String?, login: String, userId: String?) {
        postWhisper(account ?: return, WhisperPartner(login.lowercase(), userId))
    }

    /**
     * Shows in the conversation the answer [text] that was not sent and why, as a line from Chatter.
     * Twitch refuses whispers for reasons the app cannot predict. Both go once the inbox has a
     * whisper with [id]: one not confirmed in time can still turn out sent.
     */
    suspend fun showWhisperFailed(account: String?, login: String, userId: String?, id: String, text: String, reason: String) {
        val failure = WhisperFailure(text, reason, System.currentTimeMillis(), id)
        postWhisper(account ?: return, WhisperPartner(login.lowercase(), userId), failure = failure)
    }

    /**
     * Brings the whisper notifications in line with the inbox, without a sound: an answer written
     * in the app joins its conversation, and one whose whispers were all read goes away. That is
     * how opening a conversation removes its notification, and only its own. With [repost] those that
     * did not change are posted again too.
     */
    suspend fun refreshWhispers(repost: Boolean = false) {
        // Counted from what each update left up: a notification just cancelled can still be listed.
        val shown = HashSet<String>()
        for (notification in shownWhispers()) {
            val extras = notification.notification.extras
            val owner = extras.getString(EXTRA_WHISPER_OWNER)
            val login = extras.getString(EXTRA_WHISPER_PARTNER)
            if (owner == null || login == null) continue
            if ("$owner/$login" in announcing) {
                notification.notification.shortcutId?.let(shown::add)
                continue
            }
            postWhisper(owner, WhisperPartner(login, extras.getString(EXTRA_WHISPER_PARTNER_ID)), repost = repost)?.let(shown::add)
        }
        // Only from the app's shortcuts: Android keeps them cached for the conversation settings.
        val published = publishedWhisperShortcuts()
        val gone = published.filter { it !in shown }
        if (gone.isEmpty()) return
        runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, gone) }
        published -= gone.toSet()
        gone.forEach(whisperShortcutLooks::remove)
    }

    /**
     * Removes the notification of the whispers [owner] got from [partner], unless one came that is
     * not read yet: that one's own update is on its way or already up. The shortcut stays until the
     * next [refreshWhispers], which needs the login to be read and would take the others down before.
     */
    suspend fun clearWhispersWith(owner: String, partner: WhisperPartner) = whisperLock.withLock {
        if (whisperNotificationLines(whispersWith(owner, partner)).isNotEmpty()) return@withLock
        shownWhispers()
            .filter { shown -> shown.notification.extras.let { it.getString(EXTRA_WHISPER_OWNER) == owner && partner.isShownIn(it) } }
            .forEach { manager.cancel(it.tag, WHISPER_NOTIFICATION_ID) }
    }

    /** See [whisperShortcuts]. */
    private fun publishedWhisperShortcuts(): MutableSet<String> = whisperShortcuts ?: synchronized(this) {
        whisperShortcuts ?: runCatching { ShortcutManagerCompat.getDynamicShortcuts(context) }.getOrDefault(emptyList())
            .map { it.id }
            .filterTo(ConcurrentHashMap.newKeySet<String>()) { isWhisperShortcut(it) }
            .also { whisperShortcuts = it }
    }

    /**
     * Deletes the shortcuts of [owner]'s whisper conversations that are gone from the inbox, and
     * with them the settings Android keeps for each.
     */
    fun keepWhisperShortcuts(owner: String, conversations: List<WhisperConversation>) {
        val kept = conversations.mapTo(HashSet()) { whisperShortcutId(owner, it.userId ?: it.login) }
        val before = keptWhisperShortcuts
        keptWhisperShortcuts = owner to kept
        // Looked at the first time too: a conversation may have gone while the app was closed.
        if (before != null && before.first == owner && kept.containsAll(before.second)) return
        removeWhisperShortcuts { isWhisperShortcut(it, owner) && it !in kept }
    }

    /** Deletes the whisper shortcuts of accounts removed from the phone. */
    fun forgetWhisperShortcuts(owners: Set<String>) {
        removeWhisperShortcuts { id -> owners.any { isWhisperShortcut(id, it) } }
    }

    private fun removeWhisperShortcuts(stale: (String) -> Boolean) {
        val all = ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED
        runCatching {
            val ids = ShortcutManagerCompat.getShortcuts(context, all).map { it.id }.filter(stale)
            if (ids.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, ids)
            whisperShortcuts?.removeAll(ids.toSet())
            ids.forEach(whisperShortcutLooks::remove)
        }
    }

    /**
     * Removes all mentions and whispers when the active account changes. Otherwise a whisper would
     * keep showing someone else's private message, and its reply would go out as the wrong account.
     * Whatever is posted after the call checks the account itself.
     */
    fun clearConversations() {
        scope.launch(worker) {
            recent.keys.toList().forEach(::clearNow)
            // Those posted before the process last ended are not in [recent].
            runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
                .filter { it.id == MENTION_NOTIFICATION_ID }
                .forEach { manager.cancel(it.tag, MENTION_NOTIFICATION_ID) }
            clearWhispers()
        }
    }

    /**
     * Shortcuts and notifications open the app through the launcher icon's alias (see
     * [appLaunchIntent]), so with a new icon those set up before would lead nowhere. What is up is
     * posted again without a sound; of the rest the shortcuts change, which Android keeps for the
     * share sheet and the conversation settings.
     */
    suspend fun launcherIconChanged() {
        withContext(worker) {
            moveShortcutsToLauncherIcon(context)
            whisperShortcutLooks.clear()
            val setUp = conversations.toMap()
            conversations.clear()
            val up = runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            val shown = up.mapNotNullTo(HashSet()) { it.tag }
            val shownAgain = setUp.mapNotNullTo(HashSet()) { (channel, look) ->
                val lines = recent[channel]?.takeIf { mentionTag(channel) in shown } ?: return@mapNotNullTo null
                show(channel, lines, look.second, activeAccount(), alert = false)
                mentionTag(channel)
            }
            up.filter { it.id != WHISPER_NOTIFICATION_ID && it.tag !in shownAgain }.forEach(::openThroughNewIcon)
        }
        refreshWhispers(repost = true)
    }

    /** For what cannot be built again: its stream or lines are not kept, or were lost with the last process. */
    private fun openThroughNewIcon(shown: StatusBarNotification) {
        val open = when (shown.id) {
            LIVE_NOTIFICATION_ID -> openLiveIntent(context, shown.tag.removePrefix(LIVE_TAG_PREFIX))
            MENTION_NOTIFICATION_ID -> openChannelIntent(context, shown.tag.removePrefix(mentionTag("")))
            NOT_LISTENING_ID, LOGIN_ENDED_ID, LOGIN_ENDING_ID -> openChannelIntent(context, null)
            else -> return
        }
        nm.notify(
            shown.tag,
            shown.id,
            Notification.Builder.recoverBuilder(context, shown.notification).setContentIntent(open).setOnlyAlertOnce(true).build(),
        )
    }

    private fun clearWhispers() {
        shownWhispers().forEach { manager.cancel(it.tag, WHISPER_NOTIFICATION_ID) }
    }

    private fun shownWhispers() = runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
        .filter { it.id == WHISPER_NOTIFICATION_ID && it.tag != null }

    /**
     * Shows [owner]'s conversation with [partner] as the inbox holds it. Only [alert] or a [failure]
     * puts up a notification that is not there, so one the user swiped away stays away. An answer's
     * failure stays until the notification goes. Without a change it is left as it is, unless
     * [repost]. Returns the shortcut of the notification left up, or null if none is.
     */
    private suspend fun postWhisper(
        owner: String,
        partner: WhisperPartner,
        alert: Boolean = false,
        failure: WhisperFailure? = null,
        repost: Boolean = false,
    ): String? =
        whisperLock.withLock {
            val shown = shownWhispers().firstOrNull { partner.isShownIn(it.notification.extras) }
            val tag = shown?.tag ?: partner.userId ?: partner.login
            val before = shown?.notification?.extras
            if (before == null && !alert && failure == null) return@withLock null
            val whispers = whispersWith(owner, partner)
            val lines = whisperNotificationLines(whispers)
            withContext(worker) {
                val failures = (before?.let(WhisperFailure::from).orEmpty() + listOfNotNull(failure))
                    .filter { failed -> whispers.none { it.id == failed.id } }
                    .takeLast(MAX_WHISPER_FAILURES)
                val stays = whisperNotificationStays(
                    hasLines = lines.isNotEmpty(),
                    hadLines = before != null && !before.getString(EXTRA_WHISPER_CONTENT).orEmpty().startsWith("|"),
                    failsNow = failure != null,
                    hasFailures = failures.isNotEmpty(),
                )
                // Checked last, where clearConversations runs too: a whisper held up meanwhile must
                // not show in another account's notifications, or answer as [owner] there.
                if (owner != activeAccount() || whispers.isEmpty() || !stays) {
                    if (before != null) manager.cancel(tag, WHISPER_NOTIFICATION_ID)
                    return@withContext null
                }
                val content = lines.joinToString(",") { it.id } + "|" + failures.lastOrNull()?.timestamp
                if (!alert && !repost && before?.getString(EXTRA_WHISPER_CONTENT) == content) return@withContext shown?.notification?.shortcutId
                notifyWhisperConversation(owner, partner, tag, whispers, lines, failures, content, alert)
            }
        }

    /** Returns the notification's shortcut, or null if it could not be posted. */
    private fun notifyWhisperConversation(
        owner: String,
        partner: WhisperPartner,
        tag: String,
        /** The whole conversation, newest first. */
        whispers: List<InboxWhisper>,
        lines: List<InboxWhisper>,
        failures: List<WhisperFailure>,
        content: String,
        alert: Boolean,
    ): String? {
        // Their newest whisper has their current name.
        val theirs = whispers.firstOrNull { !it.outgoing } ?: whispers.first()
        val login = theirs.login.lowercase()
        val name = chatterName(theirs.displayName, login, settings.value.nameStyle, nicknameOf(login))
        val userId = partner.userId ?: whispers.firstNotNullOfOrNull { it.userId }
        val shortcutId = whisperShortcutId(owner, userId ?: login)
        val picture = senderIcon(login)
        // Again when the name or picture changed since; the picture is one object while cached.
        val looks = whisperShortcutLooks[shortcutId]
        if (looks == null || looks.first != name || looks.second !== picture) {
            runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, whisperShortcut(context, shortcutId, name, login, picture)) }
            whisperShortcutLooks[shortcutId] = name to picture
        }
        publishedWhisperShortcuts() += shortcutId

        val me = Person.Builder().setName(context.getString(R.string.notif_me)).build()
        val sender = Person.Builder().setName(name).setKey(login).setIcon(picture).build()
        val style = NotificationCompat.MessagingStyle(me)
        val messages = lines.map {
            // MessagingStyle reads a null person as the user.
            NotificationCompat.MessagingStyle.Message(it.text, it.timestamp, if (it.outgoing) null else sender)
        }
        val app = Person.Builder().setName(context.getString(R.string.app_name)).setKey(APP_PERSON_KEY).build()
        val notSent = failures.flatMap {
            listOf(
                NotificationCompat.MessagingStyle.Message(it.text, it.timestamp, null as Person?),
                NotificationCompat.MessagingStyle.Message(it.reason, it.timestamp, app),
            )
        }
        (messages + notSent).sortedBy { it.timestamp }.forEach(style::addMessage)

        val extras = Bundle().apply {
            putString(EXTRA_WHISPER_OWNER, owner)
            putString(EXTRA_WHISPER_PARTNER, partner.login)
            putString(EXTRA_WHISPER_PARTNER_ID, partner.userId)
            putString(EXTRA_WHISPER_CONTENT, content)
            if (failures.isNotEmpty()) putString(EXTRA_WHISPER_FAILURES, AppJson.encodeToString(failures))
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_WHISPERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP_WHISPERS)
            .setAutoCancel(true)
            .setContentIntent(openWhispersIntent(login))
            .setShortcutId(shortcutId)
            .setLocusId(LocusIdCompat(shortcutId))
            .addAction(whisperReplyAction(login, userId, owner))
            .addAction(
                markReadAction(contentUri("whispers-read", login)) {
                    putExtra(EXTRA_WHISPER, login).putExtra(EXTRA_WHISPER_USER_ID, userId).putExtra(EXTRA_ACCOUNT, owner)
                    putExtra(EXTRA_WHISPERS_UP_TO, lines.maxOfOrNull { it.timestamp } ?: 0)
                },
            )
            // As for mentions: only a new whisper sounds, not the user's answer or a refresh.
            .setOnlyAlertOnce(!alert)
            .addExtras(extras)
            // On a lock screen that hides private content, only "a new whisper" is shown.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_WHISPERS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.notif_whisper_public))
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .build(),
            )
            .build()
        makeRoom(WHISPER_NOTIFICATION_ID, tag)
        return shortcutId.takeIf { tryToPost(tag, WHISPER_NOTIFICATION_ID, notification) }
    }

    /** Whether a notification with these [extras] shows the conversation with this person. */
    private fun WhisperPartner.isShownIn(extras: Bundle): Boolean {
        val id = extras.getString(EXTRA_WHISPER_PARTNER_ID)
        return if (userId != null && id != null) userId == id else login == extras.getString(EXTRA_WHISPER_PARTNER)
    }

    /** An answer from the notification that was not sent; shown until the notification goes, as nothing else keeps it. */
    @Serializable
    private class WhisperFailure(
        val text: String,
        val reason: String,
        /** Milliseconds since the epoch, by the phone's clock. */
        val timestamp: Long,
        val id: String,
    ) {
        companion object {
            fun from(extras: Bundle): List<WhisperFailure> =
                decodeStored(extras.getString(EXTRA_WHISPER_FAILURES), emptyList<WhisperFailure>(), "unsent whispers").orEmpty()
        }
    }

    /** Opens the conversation with [login]; the data URI keeps each person's intent distinct. */
    private fun openWhispersIntent(login: String): PendingIntent {
        val intent = appLaunchIntent(context, channel = null)
            .setData(contentUri("whisper", login))
            .putExtra(EXTRA_INBOX_TAB, INBOX_TAB_WHISPERS)
            .putExtra(EXTRA_WHISPER_LOGIN, login)
        return contentIntent(context, intent)
    }

    /** Answers as [owner], the account the whisper was sent to. */
    private fun whisperReplyAction(login: String, userId: String?, owner: String): NotificationCompat.Action {
        val intent = Intent(context, ReplyReceiver::class.java)
            .setData(replyUri(REPLY_WHISPER, login))
            .putExtra(EXTRA_WHISPER, login)
            .putExtra(EXTRA_WHISPER_USER_ID, userId)
            .putExtra(EXTRA_ACCOUNT, owner)
        return replyAction(intent)
    }

    /**
     * The notification channel and the conversation shortcut a notification points to, set up when
     * the channel's name or picture changed. [me.lesh.chatter.util.ChannelShortcuts] publishes the
     * same shortcut, but it has to exist before the notification arrives, and a mention can arrive
     * before the channel list, e.g. right after restoring a backup. Returns the shortcut's id.
     */
    private fun setUpConversation(channel: String, name: String, icon: IconCompat): String {
        val before = conversations[channel]
        if (before == null || before.first != name || before.second !== icon) {
            ensureChannel(channel, name)
            runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, channelShortcut(context, channel, name, icon)) }
            conversations[channel] = name to icon
        }
        return channelShortcutId(channel)
    }

    private fun mentionReplyAction(channel: String, account: String?): NotificationCompat.Action {
        val intent = Intent(context, ReplyReceiver::class.java)
            .setData(replyUri(REPLY_CHANNEL, channel))
            .putExtra(EXTRA_CHANNEL, channel)
            .putExtra(EXTRA_ACCOUNT, account)
        return replyAction(intent)
    }

    /**
     * Reply without opening the app. The intent must be mutable: Android writes the typed text into
     * it before handing it to [ReplyReceiver].
     */
    private fun replyAction(intent: Intent): NotificationCompat.Action {
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val label = context.getString(R.string.notif_reply)
        return NotificationCompat.Action.Builder(R.drawable.ic_notification, label, pending)
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel(label).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            // It writes as the user, so a locked phone asks to unlock first.
            .setAuthenticationRequired(true)
            .build()
    }

    /** [target] keeps the buttons of two notifications apart, for the same reason as [replyUri]. */
    private fun markReadAction(target: Uri, whose: Intent.() -> Unit): NotificationCompat.Action {
        val intent = Intent(context, MarkReadReceiver::class.java).setData(target).apply(whose)
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_done_all, context.getString(R.string.notif_mark_read), pending)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }

    private fun bubbleUri(channel: String): Uri = "chatter://channel/$channel".toUri()

    private fun bubbleMetadata(channel: String, icon: IconCompat, message: String?): NotificationCompat.BubbleMetadata {
        // The data URI makes each channel its own document, so two channels can bubble side by
        // side.
        val intent = Intent(context, BubbleActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(bubbleUri(channel))
            .putExtra(EXTRA_CHANNEL, channel)
            .putExtra(EXTRA_MESSAGE, message)
        val pending = PendingIntent.getActivity(
            context,
            channel.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return NotificationCompat.BubbleMetadata.Builder(pending, icon)
            .setDesiredHeight(BUBBLE_HEIGHT_DP)
            // Keeps the notification; an unopened bubble is easy to miss.
            .setSuppressNotification(false)
            .build()
    }

    companion object {
        const val CHANNEL_CONNECTION = "connection"
        /** Groups the per-channel mention channels in the system settings. */
        private const val GROUP_MENTIONS = "mentions"
        private const val GROUP = "mentions"
        const val CHANNEL_WHISPERS = "whispers"
        private const val GROUP_WHISPERS = "whispers"
        /** Whisper notifications are told apart by their tag, the person's user id or login, not by id. */
        private const val WHISPER_NOTIFICATION_ID = 2
        private const val EXTRA_WHISPER_OWNER = "me.lesh.chatter.whisper.OWNER"
        /** Lower case, as the notification was first posted for. */
        private const val EXTRA_WHISPER_PARTNER = "me.lesh.chatter.whisper.PARTNER"
        private const val EXTRA_WHISPER_PARTNER_ID = "me.lesh.chatter.whisper.PARTNER_ID"
        /** The ids of the whispers shown and the time of a failure note, to skip an update that changes nothing. */
        private const val EXTRA_WHISPER_CONTENT = "me.lesh.chatter.whisper.CONTENT"
        private const val EXTRA_WHISPER_FAILURES = "me.lesh.chatter.whisper.FAILURES"
        /** As many as fit into the six lines of a mention notification, each with its reason. */
        private const val MAX_WHISPER_FAILURES = 3
        private const val APP_PERSON_KEY = "chatter"
        const val CHANNEL_PROBLEMS = "problems"
        const val CHANNEL_LIVE = "live"
        private const val LIVE_NOTIFICATION_ID = 4
        /** One live notification per channel, told apart by tag. */
        private const val LIVE_TAG_PREFIX = "live:"
        private const val NOT_LISTENING_ID = 3
        private const val LOGIN_ENDED_ID = 5
        private const val MENTION_NOTIFICATION_ID = 6
        /** One reminder per account, told apart by its user id as the tag. */
        private const val LOGIN_ENDING_ID = 7
        /** The data URI distinguishes content intents; their request code stays stable. */
        private const val CONTENT_REQUEST_CODE = 0

        /** The notification channel for mentions in [channel]. */
        fun mentionChannelId(channel: String): String = "mentions:$channel"

        /** The full channel name keeps mention notifications apart even when their hashes collide. */
        internal fun mentionTag(channel: String): String = "mention:$channel"

        private const val BUBBLE_HEIGHT_DP = 620
        private const val MAX_SENDER_ICONS = 100
        /** Key of the text typed into the reply action. */
        const val KEY_REPLY = "reply"

        private const val REPLY_CHANNEL = "channel"
        private const val REPLY_WHISPER = "whisper"

        /**
         * Makes each conversation's reply PendingIntent distinct. Android compares PendingIntents
         * by target, action and data, never by extras; with the conversation only in the extras,
         * two conversations with the same hash shared one PendingIntent and replies went to the
         * wrong person.
         */
        internal fun replyUri(kind: String, target: String): Uri =
            Uri.Builder().scheme("chatter").authority("reply").appendPath(kind).appendPath(target).build()

        /** Makes what a tap opens distinct, for the same reason as [replyUri]. */
        private fun contentUri(kind: String, target: String?, message: String? = null): Uri =
            Uri.Builder().scheme("chatter").authority("notification").appendPath(kind)
                .apply { listOfNotNull(target, message).forEach(::appendPath) }
                .build()

        private fun contentIntent(context: Context, intent: Intent): PendingIntent =
            PendingIntent.getActivity(context, CONTENT_REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        /** Opens [channel]'s chat, adding it to the list if it is not there; see LiveAlerts. */
        fun openLiveIntent(context: Context, channel: String): PendingIntent {
            val intent = appLaunchIntent(context, null)
                .setData(contentUri("live", channel))
                .putExtra(EXTRA_LIVE_CHANNEL, channel)
            return contentIntent(context, intent)
        }

        /** Opens [channel]'s chat, scrolled to [message] if given. */
        fun openChannelIntent(context: Context, channel: String?, message: String? = null): PendingIntent {
            val intent = appLaunchIntent(context, channel)
                .setData(contentUri("channel", channel, message))
                .putExtra(EXTRA_MESSAGE, message)
            return contentIntent(context, intent)
        }
    }
}

/**
 * What [ChatNotifier.buzz] vibrates as. Touch feedback if it can: while a watch takes over the
 * notifications, Android drops their vibrations on the phone, and the watch gets nothing from this
 * one. With touch vibration off in Android (0), Android would drop that instead, so its switch for
 * notifications decides. With that one off (0), nothing may vibrate, and as a notification Android
 * drops it.
 */
internal fun buzzUsage(touchVibration: () -> Int, notificationVibration: () -> Int): Int {
    // Android refuses some settings to apps by throwing.
    fun isOff(setting: () -> Int) = runCatching(setting).getOrNull() == 0
    val asNotification = isOff(touchVibration) || isOff(notificationVibration)
    return if (asNotification) VibrationAttributes.USAGE_NOTIFICATION else VibrationAttributes.USAGE_TOUCH
}

private const val TAG = "Notifications"
