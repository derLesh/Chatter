package me.lesh.chatter.emotes

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.chat.ChatRepository
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.SevenTvSetState
import me.lesh.chatter.settings.Settings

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
    private val login: StateFlow<AuthState>,
    private val settings: StateFlow<Settings>,
    /** Returns once [settings] holds what is stored: by default 7TV is on. */
    private val awaitSettings: suspend () -> Unit,
    private val scope: CoroutineScope,
    /** Injected for tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val sevenTvRefreshes = HashMap<String, Job>()

    fun start() {
        // Subscribe to the sets and users of the loaded channels, as far as 7TV is switched on.
        val badgesOn = settings.map { BadgeProvider.SevenTv in it.badgeProviders }.distinctUntilChanged()
        val emotesOn = settings.map { EmoteProvider.SevenTv in it.emoteProvidersOn }.distinctUntilChanged()
        // Watched too: the chat keeps the channels' ids after a logout, for the next login.
        val reading = login.map { it is AuthState.LoggedIn || it is AuthState.Guest }.distinctUntilChanged()
        scope.launch {
            awaitSettings()
            var remembering: Boolean? = null
            combine(emotes.version, reading, emotesOn, badgesOn) { _, reading, _, on -> on to if (reading) subscriptions(on) else emptySet() }
                .collect { (on, subscriptions) ->
                    // First: 7TV says who wears what once, so nothing of it may come while it is not wanted yet.
                    if (on != remembering) withContext(io) { badges.rememberSevenTv(on) }
                    remembering = on
                    client.setSubscriptions(subscriptions)
                }
        }
        scope.launch(io) {
            settings.map { it.sevenTvPaints }.distinctUntilChanged().collect { on ->
                badges.rememberPaints(on)
                if (on) client.startOver()
            }
        }
        scope.launch {
            // A start in the background, e.g. after a phone restart, connects only once the app is opened.
            var connected = false
            chat.windows.anyVisible.collectLatest { active ->
                if (active) {
                    // On a quick return the socket stayed open and may already have caught up.
                    val before = if (connected) null else client.catchUps.value
                    connected = true
                    client.start()
                    coroutineScope {
                        // Also for channels whose first load failed and so were never subscribed.
                        launch { reloadAll() }
                        client.catchUps.collectLatest { if (it != before) catchUp() }
                    }
                } else if (connected) {
                    // Not in this block, which a quick return to the app cancels.
                    scope.launch(io) { badges.keepCosmetics() }
                    delay(BACKGROUND_GRACE_MS)
                    connected = false
                    AppLog.i(TAG, "Closing 7TV events after ${BACKGROUND_GRACE_MS / 60_000} min in the background")
                    client.stop()
                    scope.launch(io) { badges.keepCosmetics() }
                }
            }
        }
        scope.launch {
            client.collectEvents(::handle)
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
        const val CATCH_UP_RETRY_FIRST_MS = 30_000L
        const val CATCH_UP_RETRY_MAX_MS = 5 * 60_000L
        const val TAG = "SevenTvLive"
        const val BACKGROUND_GRACE_MS = 30 * 60_000L
    }
}
