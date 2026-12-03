package me.lesh.chatter.emotes

import android.content.Context
import me.lesh.chatter.R
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.chat.ChatRepository
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.net.SevenTvSetState
import me.lesh.chatter.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the 7TV emotes, badges and paints of every joined channel current via the EventAPI and
 * reports emote changes in the chat (if enabled).
 *
 * To save battery the connection only runs while the app is on screen; every new connection catches
 * up on the emotes.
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
            var remembering: Boolean? = null
            combine(emotes.version, emotesOn, badgesOn) { _, _, on -> on to subscriptions(on) }
                .collect { (on, subscriptions) ->
                    // First: 7TV says who wears what once, so nothing of it may come while it is not wanted yet.
                    if (on != remembering) withContext(Dispatchers.IO) { badges.rememberSevenTv(on) }
                    remembering = on
                    client.setSubscriptions(subscriptions)
                }
        }
        scope.launch(Dispatchers.IO) {
            settings.map { it.sevenTvPaints }.distinctUntilChanged().collect { on ->
                badges.rememberPaints(on)
                if (on) client.startOver()
            }
        }
        scope.launch {
            chat.windows.anyVisible.collectLatest { active ->
                if (active) {
                    val before = client.timesSubscribed.value
                    client.start()
                    coroutineScope {
                        // Also for channels whose first load failed and so were never subscribed.
                        launch { reloadAll() }
                        // Subscribed first, so nothing changes unseen between the question and the pushes.
                        withTimeoutOrNull(CONNECTION_WAIT_MS) { client.timesSubscribed.first { it != before } }
                        client.timesSubscribed.collectLatest { catchUp() }
                    }
                } else {
                    client.stop()
                    // Not in this block, which a quick return to the app cancels.
                    scope.launch(Dispatchers.IO) { badges.keepCosmetics() }
                }
            }
        }
        scope.launch {
            client.events.collect { handle(it) }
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

    /** Loads the 7TV sets that changed unseen. Until 7TV says which, it is asked again. */
    private suspend fun catchUp() {
        var wait = CATCH_UP_RETRY_FIRST_MS
        while (true) {
            emotes.outdatedSevenTv()?.let { return it.forEach { (channelId, state) -> refreshSevenTv(channelId, state) } }
            delay(wait)
            wait = (wait * 2).coerceAtMost(CATCH_UP_RETRY_MAX_MS)
        }
    }

    private suspend fun reloadAll() {
        // Global emotes load once at login; this is the only retry if that failed. Returns at once
        // if they are loaded.
        emotes.loadGlobal()
        chat.rooms.knownIds().forEach { id -> emotes.refreshChannel(id) }
    }

    /**
     * Not awaited, so events arriving meanwhile do not have to wait. A newer
     * refresh of the same channel cancels the older one, so a set switched away from cannot land last.
     */
    private fun refreshSevenTv(channelId: String, state: SevenTvSetState? = null) = synchronized(sevenTvRefreshes) {
        sevenTvRefreshes.remove(channelId)?.cancel()
        val job = scope.launch { emotes.refreshSevenTv(channelId, state) }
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
        /** A connection that takes longer is not waited for with the question what changed. */
        const val CONNECTION_WAIT_MS = 10_000L

        const val CATCH_UP_RETRY_FIRST_MS = 30_000L
        const val CATCH_UP_RETRY_MAX_MS = 5 * 60_000L
    }
}
