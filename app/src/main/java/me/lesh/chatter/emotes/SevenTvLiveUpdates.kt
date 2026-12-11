package me.lesh.chatter.emotes

import android.content.Context
import me.lesh.chatter.R
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.chat.ChatRepository
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the 7TV emotes, badges and paints of every joined channel current via the EventAPI and
 * reports emote changes in the chat (if enabled).
 *
 * The connection stays up for [BACKGROUND_GRACE_MS] after the app leaves the screen: 7TV tells who
 * wears which badge and paint only at the moment they write, so messages written meanwhile would
 * otherwise keep their plain Twitch color. After that its heartbeats, a wakeup every 45 s or so, cost
 * more battery than they bring, and coming back reconnects and reloads the emotes once.
 */
class SevenTvLiveUpdates(
    private val context: Context,
    private val client: SevenTvEventClient,
    private val emotes: EmoteRepository,
    private val badges: BadgeRepository,
    private val chat: ChatRepository,
    private val settings: StateFlow<Settings>,
    private val scope: CoroutineScope,
) {
    private val sevenTvRefreshes = HashMap<String, Job>()

    fun start() {
        // Subscribe to the sets and users of the loaded channels, as far as 7TV is switched on.
        val badgesOn = settings.map { BadgeProvider.SevenTv in it.badgeProviders }.distinctUntilChanged()
        val emotesOn = settings.map { EmoteProvider.SevenTv in it.emoteProvidersOn }.distinctUntilChanged()
        scope.launch {
            combine(emotes.version, emotesOn, badgesOn) { _, _, badges -> subscriptions(badges) }
                .collect { client.setSubscriptions(it) }
        }
        scope.launch(Dispatchers.IO) {
            badgesOn.collect { on -> if (!on) badges.forgetCosmetics() }
        }
        scope.launch {
            // A start in the background, e.g. after a phone restart, connects only once the app is opened.
            var connected = false
            chat.windows.anyVisible.collectLatest { active ->
                if (active) {
                    connected = true
                    client.start()
                    // Catches up on changes missed while away, and on channels whose first load
                    // failed and so were never subscribed.
                    reloadAll()
                } else if (connected) {
                    // Not in this block, which a quick return to the app cancels.
                    scope.launch(Dispatchers.IO) { badges.keepCosmetics() }
                    delay(BACKGROUND_GRACE_MS)
                    connected = false
                    AppLog.i(TAG, "Closing 7TV events after ${BACKGROUND_GRACE_MS / 60_000} min in the background")
                    client.stop()
                    scope.launch(Dispatchers.IO) { badges.keepCosmetics() }
                }
            }
        }
        scope.launch {
            client.events.collect { handle(it) }
        }
        // A connection lost while the app was open missed the changes in between, however
        // recently the sets were loaded.
        scope.launch {
            client.reconnected.collect { chat.rooms.knownIds().forEach(::refreshSevenTv) }
        }
    }

    /**
     * The emote sets of every channel plus its cosmetics. 7TV badges are only pushed per channel
     * since the cosmetics endpoint was retired; Chatterino does the same. Paints come with the
     * badges and are only shown with them, so [badges] decides for both.
     */
    private fun subscriptions(badges: Boolean): Set<SevenTvSubscription> =
        emotes.sevenTvSubscriptions() + if (!badges) emptySet() else chat.rooms.knownIds().flatMap { roomId ->
            listOf(
                SevenTvSubscription.ofChannel("cosmetic.create", roomId),
                SevenTvSubscription.ofChannel("entitlement.create", roomId),
                SevenTvSubscription.ofChannel("entitlement.delete", roomId),
            )
        }

    private suspend fun reloadAll() {
        // Global emotes load once at login; this is the only retry if that failed. Returns at once
        // if they are loaded.
        emotes.loadGlobal()
        chat.rooms.knownIds().forEach { id -> emotes.refreshChannel(id) }
    }

    /**
     * Not awaited, so events arriving meanwhile do not fill the buffer and get dropped. A newer
     * refresh of the same channel cancels the older one, so a set switched away from cannot land last.
     */
    private fun refreshSevenTv(channelId: String) = synchronized(sevenTvRefreshes) {
        sevenTvRefreshes.remove(channelId)?.cancel()
        val job = scope.launch { emotes.refreshSevenTv(channelId) }
        sevenTvRefreshes[channelId] = job
        job.invokeOnCompletion { synchronized(sevenTvRefreshes) { sevenTvRefreshes.remove(channelId, job) } }
    }

    private fun handle(event: SevenTvEvent) {
        val actor = event.actor ?: context.getString(R.string.seventv_someone)
        when (event) {
            is SevenTvEvent.EmoteSetUpdate -> {
                emotes.noteSevenTvPush(event)
                emotes.channelsForSevenTvSet(event.setId).forEach { channelId ->
                    val update = emotes.applySevenTvUpdate(channelId, event)
                    if (update.needsReload) refreshSevenTv(channelId)
                    val added = update.added
                    val channel = chat.rooms.channelOf(channelId)?.takeIf { settings.value.sevenTvEvents } ?: return@forEach
                    if (added.isNotEmpty()) {
                        chat.postNotice(
                            channel,
                            context.getString(R.string.seventv_added, actor),
                            added.flatMap { listOf(Segment.EmoteSeg(it), Segment.Text(" ${it.name} ")) },
                        )
                    }
                    event.removed.forEach { chat.postNotice(channel, context.getString(R.string.seventv_removed, actor, it.name)) }
                    event.renamed.forEach { (old, new) ->
                        chat.postNotice(channel, context.getString(R.string.seventv_renamed, actor, old.name), listOf(Segment.Text(new.name)))
                    }
                }
            }
            is SevenTvEvent.BadgeCreated -> badges.sevenTvBadge(event.id, event.name, event.tooltip)
            is SevenTvEvent.PaintCreated -> badges.sevenTvPaint(event.paint)
            is SevenTvEvent.EntitlementChanged -> {
                // Still on its way when the badges were switched off, which forgot all of them.
                if (BadgeProvider.SevenTv !in settings.value.badgeProviders) return
                when (event.cosmetic) {
                    SevenTvEvent.Cosmetic.Badge -> badges.sevenTvWearer(event.twitchUserId, event.refId, event.worn)
                    SevenTvEvent.Cosmetic.Paint -> badges.sevenTvPaintWearer(event.twitchUserId, event.refId, event.worn)
                }
                event.twitchLogin?.let { chat.sevenTvStyleChanged(it, event.twitchUserId) }
            }
            is SevenTvEvent.ActiveSetChanged -> {
                emotes.channelsForSevenTvUser(event.userId).forEach { channelId ->
                    refreshSevenTv(channelId)
                    val channel = chat.rooms.channelOf(channelId)?.takeIf { settings.value.sevenTvEvents } ?: return@forEach
                    val notice = event.newSetName?.let { context.getString(R.string.seventv_set_changed_to, actor, it) }
                        ?: context.getString(R.string.seventv_set_changed, actor)
                    chat.postNotice(channel, notice)
                }
            }
        }
    }

    private companion object {
        const val TAG = "SevenTvLive"
        const val BACKGROUND_GRACE_MS = 30 * 60_000L
    }
}
