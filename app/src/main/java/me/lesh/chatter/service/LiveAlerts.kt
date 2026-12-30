package me.lesh.chatter.service

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.net.LiveStreamsApi
import java.util.concurrent.ConcurrentHashMap

/**
 * Asks Twitch what is live, for the tabs while the app is on screen and for live notifications:
 * by default the channels in the list, and any other followed channel the user turned on. Also in
 * the background, since the moment a stream starts is the moment somebody wants its chat.
 */
class LiveAlerts(
    private val helix: LiveStreamsApi,
    private val auth: AuthRepository,
    private val channels: ChannelRepository,
    /** Whether live notifications are on, from the first value on as the user set it. */
    private val alertsOn: Flow<Boolean>,
    private val visible: StateFlow<Boolean>,
    private val notify: suspend (HelixStream) -> Unit,
    private val scope: CoroutineScope,
    /** Milliseconds; not the phone's own clock, which can be set back. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /**
     * Channels a live notification was posted for. Tapping one may add the channel to the list;
     * any other channel asked for from outside is not added, since any app can start Chatter.
     */
    private val notified = ConcurrentHashMap.newKeySet<String>()

    /**
     * Whether a live notification for [login] can be ours. The notification outlives the process and
     * [notified] does not, but outside the list only channels the user turned on notify.
     */
    suspend fun mayHaveNotified(login: String): Boolean = login in notified || channels.liveAlertTurnedOn(login)

    /** What the last look found live, or null before the first one for [alertsFor]. */
    private var live: Set<String>? = null

    /** The id of the last stream seen per channel. */
    private val lastStreams = HashMap<String, String>()

    /** By [clock], when Twitch last answered for [live]. */
    private var answeredAt = 0L

    /** The channels of the list the last look asked about. */
    private var askedList: Set<String> = emptySet()

    /** Whether the last look asked about the followed channels. */
    private var askedFollowed = false

    /** The account that is notified, or null while live notifications are off. */
    private var alertsFor: String? = null
    private var lookedAs: String? = null

    /** By [clock]; null before the first look as [lookedAs]. */
    @Volatile private var lastLook: Long? = null

    private val woken = Channel<Unit>(Channel.CONFLATED)
    private val looksDone = MutableStateFlow(0)

    fun start() {
        // Not before the login is read, which would count as a look that found nothing.
        val account = auth.state.filter { it != AuthState.Loading }.map { (it as? AuthState.LoggedIn)?.account?.userId }
        val looks = combine(account, alertsOn, visible, ::Triple).distinctUntilChanged()
        scope.launch {
            // An empty list from before it is read would make every live channel go live a moment later.
            channels.savedChannels.filterNotNull().first()
            looks.collectLatest { (account, alerts, onScreen) ->
                val userId = account.takeIf { alerts }
                // Starting over knows nothing of what was live, so what already is does not count
                // as going live.
                if (userId != alertsFor) {
                    alertsFor = userId
                    live = null
                    if (userId != null) lastLook = null
                }
                if (account != lookedAs) {
                    lookedAs = account
                    lastLook = null
                }
                // Twitch tells a guest nothing.
                if (account == null || (userId == null && !onScreen)) return@collectLatest
                val interval = if (onScreen) ON_SCREEN_POLL_MS else POLL_MS
                // Coming to the screen or leaving it does not ask again before it is due.
                while (true) {
                    awaitNextLook(interval)
                    val startedAt = clock()
                    look(userId, onScreen)
                    // Not before: one called off by the app coming to the screen is due again at once.
                    lastLook = startedAt
                    looksDone.update { it + 1 }
                }
            }
        }
    }

    private suspend fun awaitNextLook(interval: Long) {
        while (true) {
            val left = untilNextLook(lastLook, interval, clock())
            if (left == 0L) return
            // The wait stands still while the phone sleeps, [clock] does not.
            withTimeoutOrNull(left) { woken.receive() }
        }
    }

    fun untilNextBackgroundLook(): Long = untilNextLook(lastLook, POLL_MS, clock())

    /** Makes the look that came due while the phone slept, if one did, and returns once it is made. */
    suspend fun lookIfDue() {
        val before = looksDone.value
        if (untilNextBackgroundLook() > 0) return
        woken.trySend(Unit)
        looksDone.first { it != before }
    }

    private suspend fun look(userId: String?, onScreen: Boolean) {
        val list = channels.savedChannels.value.orEmpty()
        val choices = channels.liveAlerts.value
        // The tabs need the list's streams; in the background only a channel that notifies does.
        val listWanted = onScreen || (userId != null && anyWanted(choices, list))
        val listStreams = if (list.isEmpty() || !listWanted) emptyList() else {
            ask("Live status") { helix.liveStreams(list) }?.also { channels.applyLive(list, it) } ?: return
        }
        if (userId == null) return
        val askFollowed = followsReadable(auth.account) && followedWanted(choices, list)
        val followed = if (!askFollowed) emptyList() else {
            // Unknown is not offline: what was live still counts as live.
            ask("Followed streams") { helix.followedStreams(userId) } ?: return
        }
        val followedNow = followed.mapTo(HashSet()) { it.userLogin }
        val streams = (followed + listStreams).filter { it.userId != userId }.associateBy { it.userLogin }
        // Without a network for hours, one stream can have ended and the next begun. A stream that
        // only restarts between two looks stays quiet.
        val before = if (clock() - answeredAt < OLD_ANSWER_MS) live else live?.filterTo(HashSet()) { lastStreams[it] == streams[it]?.id }
        for (login in wentLive(before, streams.keys)) {
            // Added or turned on since the last look, it may have been live for hours.
            if (login !in askedList && !(askedFollowed && login in followedNow)) continue
            if (!choices.wanted(login, inList = login in list)) continue
            // Twitch's list can leave out a stream that is still running.
            if (lastStreams[login] == streams.getValue(login).id) continue
            notified += login
            notify(streams.getValue(login))
            // At once, or a look called off here would have the next one tell it again.
            live = live.orEmpty() + login
            lastStreams[login] = streams.getValue(login).id
        }
        streams.forEach { (login, stream) -> lastStreams[login] = stream.id }
        live = streams.keys
        answeredAt = clock()
        askedList = if (listWanted) list.toSet() else emptySet()
        askedFollowed = askFollowed
    }

    private suspend fun ask(what: String, request: suspend () -> List<HelixStream>): List<HelixStream>? = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "$what failed: ${e.message}")
        null
    }

    companion object {
        private const val TAG = "LiveAlerts"
        private const val POLL_MS = 3 * 60_000L
        private const val ON_SCREEN_POLL_MS = 2 * 60_000L
        private const val OLD_ANSWER_MS = 10 * 60_000L

        /** Nothing before the first look, however recently the phone, and with it the clock, started. */
        fun untilNextLook(lastLook: Long?, interval: Long, now: Long): Long =
            if (lastLook == null) 0L else (lastLook + interval - now).coerceAtLeast(0L)

        /** Channels live now that were not before; none on the first look, with [before] null. */
        fun wentLive(before: Set<String>?, now: Set<String>): Set<String> = if (before == null) emptySet() else now - before

        /** Whether a channel in [list] notifies, so the list's streams are worth asking for. */
        fun anyWanted(choices: LiveAlertChoices, list: List<String>): Boolean = list.any { choices.wanted(it, inList = true) }

        /**
         * Whether the followed streams are worth asking for: only a followed channel outside [list]
         * that was turned on needs them, and by default none is.
         */
        fun followedWanted(choices: LiveAlertChoices, list: List<String>): Boolean = choices.on.any { it !in list }

        fun followsReadable(account: Account?): Boolean = TwitchScopes.allows(account?.scopes, "user:read:follows")
    }
}
