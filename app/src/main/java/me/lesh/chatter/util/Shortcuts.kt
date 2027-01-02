package me.lesh.chatter.util

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelIdentity
import me.lesh.chatter.debug.AppLog

/** In a launch intent: open the inbox on this tab instead of a channel. */
const val EXTRA_INBOX_TAB = "inbox_tab"

/** The whisper conversation to open in the inbox: the other person's login. */
const val EXTRA_WHISPER_LOGIN = "whisper_login"

const val INBOX_TAB_MENTIONS = 0
const val INBOX_TAB_WHISPERS = 1
const val INBOX_TAB_SAVED = 2

/** In a whisper notification's reply action: who the answer goes to. */
const val EXTRA_WHISPER = "whisper"
const val EXTRA_WHISPER_USER_ID = "whisper_user_id"

/** When the newest whisper in the notification was written, in epoch milliseconds. */
const val EXTRA_WHISPERS_UP_TO = "whispers_up_to"

/**
 * In every reply action: the user id of the account the notification was for. The answer is sent as
 * that account or not at all, never as whichever account is active by then.
 */
const val EXTRA_ACCOUNT = "account"

/** In a launch intent: the channel to open. */
const val EXTRA_CHANNEL = "channel"

/** In a launch intent: the id of the message in [EXTRA_CHANNEL] to scroll to. */
const val EXTRA_MESSAGE = "message"

/**
 * A channel from a live notification. Unlike [EXTRA_CHANNEL] it may add the channel to the list,
 * but only one Chatter may have notified about; see LiveAlerts.
 */
const val EXTRA_LIVE_CHANNEL = "live_channel"

/**
 * The channel the baseline profile and the macrobenchmark read as a guest to get past the login.
 * Only the profiling builds listen; see `profilingBuildTypes` in build.gradle.kts. The benchmark
 * module repeats the name, it cannot see this constant.
 */
const val EXTRA_PROFILING_CHANNEL = "profiling_channel"

/**
 * Settings the power benchmark sets before it measures, so that two runs differ in one setting
 * only. Booleans; only the profiling builds listen, like [EXTRA_PROFILING_CHANNEL].
 */
const val EXTRA_PROFILING_DARK_THEME = "profiling_dark_theme"
const val EXTRA_PROFILING_PURE_BLACK = "profiling_pure_black"
const val EXTRA_PROFILING_ANIMATED_EMOTES = "profiling_animated_emotes"
const val EXTRA_PROFILING_SMOOTH_SCROLLING = "profiling_smooth_scrolling"
const val EXTRA_PROFILING_KEEP_SCREEN_ON = "profiling_keep_screen_on"
const val EXTRA_PROFILING_LARGE_EMOTES = "profiling_large_emotes"

private const val CHANNEL_PREFIX = "channel:"
private const val WHISPER_PREFIX = "whisper:"
private const val INBOX_ID = "inbox"
/** After every channel and the inbox, of which there are never this many. */
private const val WHISPER_RANK = 1000

/** Marks a conversation shortcut, which Android needs for bubbles and the share sheet. */
private const val CONVERSATION_CATEGORY = "android.shortcut.conversation"

fun channelShortcutId(channel: String): String = "$CHANNEL_PREFIX$channel"

/** [owner]'s conversation with [person], their user id or, while that is unknown, their login. */
fun whisperShortcutId(owner: String, person: String): String = "$WHISPER_PREFIX$owner:$person"

/** Whether [id] is a whisper conversation's shortcut, and [owner]'s if one is given. */
fun isWhisperShortcut(id: String, owner: String? = null): Boolean =
    id.startsWith(if (owner == null) WHISPER_PREFIX else "$WHISPER_PREFIX$owner:")

/**
 * Opens the app, on [channel] if given. Goes through the launcher alias instead of MainActivity:
 * the running task's root is the alias (see [AppIcon]), and an intent naming MainActivity would
 * only bring the task to front without being delivered.
 */
fun appLaunchIntent(context: Context, channel: String?): Intent =
    (
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
        )
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_CHANNEL, channel)

/**
 * A channel as an Android shortcut. Used by the launcher, the share sheet and mention
 * notifications; the last makes a notification a conversation Android can show as a bubble.
 */
fun channelShortcut(
    context: Context,
    channel: String,
    name: String,
    icon: IconCompat,
    rank: Int = 0,
): ShortcutInfoCompat = ShortcutInfoCompat.Builder(context, channelShortcutId(channel))
    .setShortLabel(name)
    .setLongLabel(name)
    .setLongLived(true)
    .setRank(rank)
    .setIcon(icon)
    .setCategories(setOf(CONVERSATION_CATEGORY))
    .setPerson(Person.Builder().setName(name).setKey(channelShortcutId(channel)).setIcon(icon).setImportant(true).build())
    .setIntent(appLaunchIntent(context, channel))
    .build()

/**
 * A whisper conversation as an Android shortcut, for its notification: Android then lists it with
 * the conversations, where it can be made a priority. Not a share target, unlike a channel's.
 */
fun whisperShortcut(context: Context, id: String, name: String, login: String, picture: IconCompat?): ShortcutInfoCompat =
    ShortcutInfoCompat.Builder(context, id)
        .setShortLabel(name)
        .setLongLabel(name)
        .setLongLived(true)
        .setRank(WHISPER_RANK)
        .setIcon(picture ?: IconCompat.createWithResource(context, R.drawable.ic_shortcut_inbox))
        .setPerson(Person.Builder().setName(name).setKey(login).setIcon(picture).build())
        .setIntent(
            appLaunchIntent(context, channel = null)
                .putExtra(EXTRA_INBOX_TAB, INBOX_TAB_WHISPERS)
                .putExtra(EXTRA_WHISPER_LOGIN, login),
        )
        .build()

/**
 * Makes the shortcuts Android has, also those pinned or kept for a conversation, open the app
 * through the launcher icon's alias of now. Their names and pictures stay.
 */
fun moveShortcutsToLauncherIcon(context: Context) {
    val alias = appLaunchIntent(context, channel = null).component ?: return
    val all = ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_CACHED or ShortcutManager.FLAG_MATCH_PINNED
    runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java)
        val moved = manager.getShortcuts(all).mapNotNull { shortcut ->
            val intent = shortcut.intent?.takeIf { it.component != alias } ?: return@mapNotNull null
            // What an update leaves out stays as it is.
            ShortcutInfo.Builder(context, shortcut.id).setActivity(alias).setIntent(Intent(intent).setComponent(alias)).build()
        }
        if (moved.isNotEmpty()) manager.updateShortcuts(moved)
    }.onFailure { AppLog.w("Shortcuts", "Could not be moved to the new launcher icon: ${it.message}") }
}

/**
 * The channels and whether there is an inbox, for the app icon's shortcuts. Again for every new
 * launcher icon: the shortcuts open the app through the icon's alias (see [appLaunchIntent]), and
 * those of the old icon lead nowhere.
 */
internal fun shortcutContents(
    identities: Flow<List<ChannelIdentity>>,
    hasInbox: Flow<Boolean>,
    launcherIcon: Flow<AppIcon?>,
): Flow<Pair<List<ChannelIdentity>, Boolean>> =
    combine(identities, hasInbox, launcherIcon.filterNotNull()) { channels, inbox, _ -> channels to inbox }

/** Keeps the app icon's shortcuts in sync with the channel list. */
class ChannelShortcuts(
    private val context: Context,
    private val identities: Flow<List<ChannelIdentity>>,
    /** False for a guest, who has no inbox to open. */
    private val hasInbox: Flow<Boolean>,
    private val launcherIcon: Flow<AppIcon?>,
    private val icons: ChannelIcons,
    private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch { shortcutContents(identities, hasInbox, launcherIcon).collect { (channels, inbox) -> publish(channels, inbox) } }
    }

    private suspend fun publish(channels: List<ChannelIdentity>, withInbox: Boolean) {
        // Android allows only a few. One slot is the inbox's, one a whisper notification's, which
        // would otherwise push the inbox out.
        val room = (ShortcutManagerCompat.getMaxShortcutCountPerActivity(context) - 2).coerceAtLeast(1)
        val shortcuts = channels.take(room).mapIndexed { index, it ->
            channelShortcut(context, it.login, it.name, icons.channel(it.login), rank = index)
        }
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts + listOfNotNull(inboxShortcut(channels.size).takeIf { withInbox }))
            removeStale(channels.map { it.login }.toSet())
        }
    }

    private fun inboxShortcut(channelCount: Int): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, INBOX_ID)
            .setShortLabel(context.getString(R.string.inbox_title))
            .setLongLabel(context.getString(R.string.inbox_title))
            .setRank(channelCount)
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_inbox))
            .setIntent(appLaunchIntent(context, channel = null).putExtra(EXTRA_INBOX_TAB, INBOX_TAB_MENTIONS))
            .build()

    /**
     * Long-lived shortcuts stay cached in the share sheet after leaving the dynamic list, so
     * removed channels are cleaned out explicitly.
     */
    private fun removeStale(logins: Set<String>) {
        val matchAll = ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED
        val stale = ShortcutManagerCompat.getShortcuts(context, matchAll)
            .map { it.id }
            .filter { it.startsWith(CHANNEL_PREFIX) && it.removePrefix(CHANNEL_PREFIX) !in logins }
        if (stale.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, stale)
    }
}
