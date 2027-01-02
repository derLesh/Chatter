package me.lesh.chatter.eventsub

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.EventSubApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.NetworkSwitch
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.random.Random

/** [event] as it reached [owner]'s session, so nothing of one account is applied to another. */
data class EventSubDelivery(val owner: String, val event: EventSubEvent)

/** What to be told about: an EventSub type in one version, for one [condition]. */
data class EventSubSubscription(val type: String, val version: String, val condition: Map<String, String>)

/**
 * The connection to Twitch's EventSub socket, for one account.
 *
 * Twitch closes a socket that has no subscription ten seconds after its welcome, and subscriptions
 * are made over Helix, naming the session. So the socket is only open while there is something to
 * subscribe to, and every new session subscribes again; a `session_reconnect` keeps them.
 *
 * Keepalives come every [KEEPALIVE_SECONDS] when nothing else does, like the IRC server's PING, so
 * the phone is not woken more often than the chat already wakes it. A socket stays on the network
 * it was opened on, so a switch to another one starts the session over; a watchdog reconnects once
 * a keepalive is overdue, for the changes Android does not report.
 */
class EventSubClient(
    private val http: OkHttpClient,
    /** The API as [owner] only, so a request after an account switch fails instead of using the next token. */
    private val apiFor: (owner: String) -> EventSubApi,
    private val scope: CoroutineScope,
    /** Milliseconds that only run forward: the phone's own clock can be set back, and waits would hang. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = Any()

    // Guarded by lock
    private var owner: String? = null
    /** Tells a new login of [owner] apart, which may be allowed what the last one was refused. */
    private var token: String? = null
    private var api: EventSubApi? = null
    private var wanted: List<EventSubSubscription> = emptyList()
    private var socket: WebSocket? = null
    /** The socket Twitch moves the session to; it replaces [socket] with its welcome. */
    private var movingTo: WebSocket? = null
    private var sessionId: String? = null
    /** Subscriptions of the current session, with Twitch's id for each. */
    private val active = HashMap<EventSubSubscription, String>()
    /** The [token] each was subscribed with. */
    private val madeWith = HashMap<EventSubSubscription, String?>()
    /**
     * Twitch said no on this session, e.g. the user is no longer a mod there. Every new session asks
     * again: Twitch does not say when somebody is a mod again, and a 400 may be about the session.
     */
    private val refused = HashSet<EventSubSubscription>()
    /** When [modSeen] last asked again for a channel's refused ones, by its id and [clock]. */
    private val askedAgainAt = HashMap<String, Long>()
    /** When a session was last given up because Twitch said it had ended, by [clock]. */
    private var sessionEndedAt: Long? = null
    private val seenMessages = LinkedHashSet<String>()
    /** Subscriptions that ended with a lost session and are not back yet. */
    private val interrupted = HashSet<EventSubSubscription>()
    private var networkUp = true
    /** Android's handle of the default network, null while there is none or it is not known. */
    private var network: Long? = null
    /** The network [socket] was opened on, or a retry after it failed; null if it was not known then. */
    private var socketNetwork: Long? = null
    private var movingToNetwork: Long? = null
    private val networkSwitch = NetworkSwitch(TAG, lock, scope, clock, ::onOtherNetwork, ::startOver)
    /** Twitch closed an unused socket; nothing is tried until the subscriptions or the login change. */
    private var idle = false
    private var attempt = 0
    /** Grows with each failed round, so a full budget is not asked about every half minute. */
    private var retryMs = FIRST_RETRY_MS
    private var reconnectJob: Job? = null
    /** By [clock], when [reconnectJob] tries again. */
    private var reconnectAt = 0L
    private var watchdogJob: Job? = null
    /** Subscribes for one session only: requests of an ended one must not use up the next one's ten seconds. */
    private var syncLoop: Job? = null
    private var syncRequests: Channel<Unit>? = null

    @Volatile private var lastActivity = 0L
    @Volatile private var silenceLimitMs = WELCOME_TIMEOUT_MS

    private val requests = Semaphore(PARALLEL_REQUESTS)

    // What does not fit is lost. The chat may be busy for seconds while a raid keeps AutoMod busy too.
    private val _events = MutableSharedFlow<EventSubDelivery>(extraBufferCapacity = 1024)
    val events: SharedFlow<EventSubDelivery> = _events

    /**
     * What [owner]'s socket should listen for, most wanted first; past Twitch's limit the rest is
     * left out. Another owner, or none, ends the session.
     */
    fun update(owner: String?, subscriptions: List<EventSubSubscription>) = synchronized(lock) {
        switchOwner(owner)
        val next = subscriptions.take(MAX_SUBSCRIPTIONS)
        if (next != wanted) {
            AppLog.d(TAG, "Wanted: ${next.size} subscriptions${if (subscriptions.size > next.size) ", ${subscriptions.size - next.size} over the limit" else ""}")
            wanted = next
            idle = false
            refused.retainAll(next.toHashSet())
            interrupted.retainAll(next.toHashSet())
        }
        when {
            owner == null || wanted.isEmpty() -> closeSockets()
            socket == null -> if (networkUp && !idle && reconnectJob?.isActive != true) open(URL)
            sessionId != null -> syncRequests?.trySend(Unit)
        }
    }

    /**
     * Ends the session of another account at once, before [update] says what [owner] wants: nothing
     * of the previous account may reach the chat after a switch or logout. With another [token] of
     * the same account, what Twitch refused is asked for again.
     */
    fun switchOwner(owner: String?, token: String? = null) = synchronized(lock) {
        if (owner == this.owner) {
            if (token != null && token != this.token) {
                this.token = token
                askAgain()
            }
            return@synchronized
        }
        closeSockets()
        interrupted.clear()
        refused.clear()
        askedAgainAt.clear()
        idle = false
        wanted = emptyList()
        this.owner = owner
        this.token = token
        api = owner?.let(apiFor)
    }

    /**
     * Twitch just said the user is a mod in [channelId], so what it refused there may be allowed
     * again. If it stays refused, further signs are left alone for a while: one comes with every
     * message the user sends.
     */
    fun modSeen(channelId: String) = synchronized(lock) {
        val again = refused.filter { it.condition["broadcaster_user_id"] == channelId }
        if (again.isEmpty()) return@synchronized
        val now = clock()
        if (askedAgainAt[channelId]?.let { now - it < MAX_RETRY_MS } == true) return@synchronized
        askedAgainAt[channelId] = now
        refused -= again.toSet()
        resume()
    }

    private fun askAgain() {
        refused.clear()
        askedAgainAt.clear()
        resume()
    }

    private fun resume() {
        idle = false
        retryMs = FIRST_RETRY_MS
        when {
            owner == null || wanted.isEmpty() -> Unit
            socket == null -> if (networkUp && reconnectJob?.isActive != true) {
                attempt = 0
                open(URL)
            }
            else -> syncRequests?.trySend(Unit)
        }
    }

    /**
     * The default network, by Android's handle, or null when there is none. Losing it stops
     * retries; when it is back, or another one takes over, the session starts over.
     */
    fun setNetwork(network: Long?) = synchronized(lock) {
        val up = network != null
        val cameBack = up && !networkUp
        networkUp = up
        this.network = network
        if (socketNetwork == null) socketNetwork = network
        when {
            !up -> closeSockets()
            cameBack -> if (owner != null && wanted.isNotEmpty()) startOver()
            onOtherNetwork() -> networkSwitch.follow()
        }
    }

    /** Whether the socket, or the retry waiting to open one after a failure, belongs to another network. */
    private fun onOtherNetwork() = (socket != null || reconnectJob?.isActive == true) && network != socketNetwork

    private fun startOver() {
        closeSockets()
        attempt = 0
        idle = false
        open(URL)
    }

    private fun closeSockets() {
        if (socket != null) AppLog.i(TAG, "Closing")
        reconnectJob?.cancel()
        watchdogJob?.cancel()
        networkSwitch.cancel()
        stopSyncLoop()
        socket?.close(NORMAL_CLOSE, null)
        movingTo?.close(NORMAL_CLOSE, null)
        socket = null
        movingTo = null
        forgetSession()
    }

    private fun forgetSession() {
        sessionId = null
        interrupted += active.keys
        active.clear()
    }

    private fun open(url: String) {
        // It may be what opens this one and still be finishing when the socket fails at once, and
        // scheduleReconnect would take it for a wait that still runs.
        reconnectJob?.cancel()
        AppLog.i(TAG, "Connecting (attempt ${attempt + 1})")
        refused.clear()
        lastActivity = clock()
        silenceLimitMs = WELCOME_TIMEOUT_MS
        val ws = http.newWebSocket(Request.Builder().url(url).build(), Listener())
        socket = ws
        socketNetwork = network
        startWatchdog(ws)
    }

    /** Reconnects once [ws] has been silent for longer than Twitch promised. */
    private fun startWatchdog(ws: WebSocket) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && !replacedIfSilent(ws)) delay(silenceLimitMs - (clock() - lastActivity))
        }
    }

    private fun replacedIfSilent(ws: WebSocket, immediate: Boolean = false): Boolean = synchronized(lock) {
        val silence = clock() - lastActivity
        if (silence < silenceLimitMs) return false
        if (socket === ws) {
            AppLog.w(TAG, "Silent for ${silence / 1000} s, reconnecting")
            scheduleReconnect(immediate)
        }
        return true
    }

    /**
     * Does what the waits here would have done by now, had they not stood still while the phone slept:
     * replaces a silent socket, or tries again. At once, as the phone may sleep again in a moment.
     */
    fun checkOverdue(): Unit = synchronized(lock) {
        val ws = socket
        if (ws != null) replacedIfSilent(ws, immediate = true)
        else if (reconnectJob?.isActive == true && clock() >= reconnectAt) open(URL)
    }

    private fun scheduleReconnect(immediate: Boolean = false) {
        socket?.cancel()
        movingTo?.cancel()
        socket = null
        movingTo = null
        forgetSession()
        watchdogJob?.cancel()
        stopSyncLoop()
        if (owner == null || wanted.isEmpty() || !networkUp || idle || reconnectJob?.isActive == true) return
        val delayMs = if (immediate) 0L else (1000L shl attempt.coerceAtMost(6)).coerceAtMost(MAX_BACKOFF_MS) + Random.nextLong(0, 1000)
        attempt++
        AppLog.i(TAG, "Trying again in ${delayMs / 1000} s (attempt $attempt)")
        reconnectAt = clock() + delayMs
        reconnectJob = scope.launch {
            delay(delayMs)
            synchronized(lock) { if (socket == null && owner != null && wanted.isNotEmpty() && networkUp) open(URL) }
        }
    }

    private fun startSyncLoop() {
        stopSyncLoop()
        val wakeUps = Channel<Unit>(Channel.CONFLATED).also { syncRequests = it }
        wakeUps.trySend(Unit)
        syncLoop = scope.launch {
            var retryInMs: Long? = null
            while (isActive) {
                if (retryInMs == null) wakeUps.receive() else withTimeoutOrNull(retryInMs) { wakeUps.receive() }
                retryInMs = sync()
            }
        }
    }

    private fun stopSyncLoop() {
        syncLoop?.cancel()
        syncLoop = null
        syncRequests = null
    }

    /**
     * Brings the session's subscriptions in line with [wanted], a few requests at a time. A new
     * session has ten seconds for its first one, so this starts right at the welcome. Returns when
     * to try again what failed, null if nothing did.
     */
    private suspend fun sync(): Long? {
        val (session, api, token, toAdd, toDrop) = synchronized(lock) {
            val session = sessionId ?: return null
            val api = api ?: return null
            val wantedSet = wanted.toHashSet()
            SyncWork(
                session,
                api,
                token,
                wanted.filter { it !in active && it !in refused },
                active.filterKeys { it !in wantedSet },
            )
        }
        if (toAdd.isEmpty() && toDrop.isEmpty()) return null
        var added = 0
        var refusedNow = 0
        var failed = 0
        var gapEnded = false
        coroutineScope {
            toDrop.forEach { (subscription, id) ->
                // Without its id it cannot be ended early; it ends with the socket.
                if (id.isEmpty()) {
                    synchronized(lock) { active.remove(subscription) }
                    return@forEach
                }
                launch {
                    requests.withPermit {
                        // Kept until Twitch confirms: a feed left running counts against its limits.
                        val ended = unsubscribe(api, id)
                        synchronized(lock) {
                            if (ended) active.remove(subscription) else failed++
                        }
                    }
                }
            }
        }
        // Only now: moving a subscription to another channel must not go over Twitch's budget on the way.
        coroutineScope {
            toAdd.forEach { subscription ->
                launch {
                    requests.withPermit {
                        if (synchronized(lock) { sessionId != session || subscription !in wanted }) return@withPermit
                        val outcome = subscribe(api, subscription, session)
                        synchronized(lock) {
                            when {
                                sessionId != session -> Unit
                                outcome is Subscribed -> {
                                    active[subscription] = outcome.id
                                    madeWith[subscription] = token
                                    if (interrupted.remove(subscription)) gapEnded = true
                                    added++
                                    // The session works, so the next lost one starts over with short waits.
                                    attempt = 0
                                }
                                // A new login may be allowed it, and has asked for another round already.
                                outcome == Refused && token != this@EventSubClient.token -> Unit
                                outcome == Refused -> {
                                    refused += subscription
                                    refusedNow++
                                }
                                outcome == SessionEnded && mayReplaceEndedSession() -> scheduleReconnect()
                                else -> failed++
                            }
                        }
                    }
                }
            }
        }
        if (gapEnded) synchronized(lock) { owner?.let { _events.tryEmit(EventSubDelivery(it, EventSubEvent.GapEnded)) } }
        AppLog.d(TAG, "Subscribed to $added, refused $refusedNow, failed $failed, dropped ${toDrop.size}")
        if (failed == 0) {
            synchronized(lock) { retryMs = FIRST_RETRY_MS }
            return null
        }
        val wait = synchronized(lock) { retryMs.also { retryMs = (it * 2).coerceAtMost(MAX_RETRY_MS) } }
        AppLog.i(TAG, "Trying the failed ones again in ${wait / 1000} s")
        return wait
    }

    /**
     * Twitch may have ended the session minutes before a missing keepalive shows it here. A new one
     * is opened for that answer only once in a while, so it cannot go on for ever if Twitch says it
     * of a session that is fine; between that, the request is just made again.
     */
    private fun mayReplaceEndedSession(): Boolean {
        val now = clock()
        if (sessionEndedAt?.let { now - it < MAX_RETRY_MS } == true) return false
        AppLog.i(TAG, "Twitch has ended the session")
        sessionEndedAt = now
        return true
    }

    private data class SyncWork(
        val session: String,
        val api: EventSubApi,
        val token: String?,
        val toAdd: List<EventSubSubscription>,
        val toDrop: Map<EventSubSubscription, String>,
    )

    private sealed interface Outcome
    private class Subscribed(val id: String) : Outcome
    private data object Refused : Outcome
    private data object SessionEnded : Outcome
    private data object Failed : Outcome

    /** Empty if Twitch does not say; it then ends with the socket. */
    private suspend fun existingId(api: EventSubApi, subscription: EventSubSubscription, session: String): String = runCatchingCancellable {
        api.findSubscription(subscription.type, subscription.condition, session).orEmpty()
    }.getOrDefault("")

    /** False if it may still run and should be ended again. */
    private suspend fun unsubscribe(api: EventSubApi, id: String): Boolean = try {
        api.unsubscribe(id)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        // Already gone.
        e.code == 404
    } catch (e: Exception) {
        false
    }

    private suspend fun subscribe(api: EventSubApi, subscription: EventSubSubscription, session: String): Outcome = try {
        Subscribed(api.subscribe(subscription.type, subscription.version, subscription.condition, session))
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        when {
            // Already there, e.g. when the answer to an earlier try was lost; its id ends it early.
            e.code == 409 -> Subscribed(existingId(api, subscription, session))
            // The token was not accepted, which says nothing about the subscription: it may just have been renewed.
            e.code == 401 && !e.missesScope || e.code == 429 || e.code >= 500 -> Failed
            // "websocket transport session does not exist or has already disconnected"
            e.code == 400 && e.apiMessage?.contains("disconnected", ignoreCase = true) == true -> SessionEnded
            else -> {
                AppLog.d(TAG, "${subscription.type} refused: HTTP ${e.code}")
                Refused
            }
        }
    } catch (e: Exception) {
        AppLog.d(TAG, "${subscription.type} failed", e)
        Failed
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = EventSubFrame.parse(text)
            synchronized(lock) {
                // Checked after parsing, under the lock: the account may have changed meanwhile.
                if (webSocket !== socket && webSocket !== movingTo) return
                lastActivity = clock()
                when (frame) {
                    is EventSubFrame.Welcome -> welcome(webSocket, frame)
                    is EventSubFrame.Notification -> {
                        // Twitch may send a message twice.
                        val fresh = seenMessages.add(frame.messageId)
                        if (seenMessages.size > MESSAGES_REMEMBERED) seenMessages.remove(seenMessages.first())
                        val owner = owner
                        if (fresh && owner != null) frame.event?.let { _events.tryEmit(EventSubDelivery(owner, it)) }
                    }
                    is EventSubFrame.Reconnect -> if (webSocket === socket && movingTo == null) {
                        AppLog.i(TAG, "Twitch moves the session")
                        movingTo = http.newWebSocket(Request.Builder().url(frame.url).build(), this)
                        movingToNetwork = network
                    }
                    is EventSubFrame.Revocation -> active.entries.firstOrNull { it.value == frame.subscriptionId }?.let {
                        AppLog.i(TAG, "Twitch ended ${it.key.type}")
                        active.remove(it.key)
                        // Logging in again revokes the old login, and its subscriptions with it.
                        if (madeWith[it.key] == token) {
                            refused += it.key
                            askedAgainAt.remove(it.key.condition["broadcaster_user_id"])
                        } else {
                            syncRequests?.trySend(Unit)
                        }
                    }
                    EventSubFrame.Keepalive -> AppLog.v(TAG, "Keepalive")
                    null -> Unit
                }
            }
        }

        /** Called with the lock held. */
        private fun welcome(webSocket: WebSocket, frame: EventSubFrame.Welcome) {
            if (webSocket === movingTo) {
                // The subscriptions came along; the old socket can go.
                socket?.close(NORMAL_CLOSE, null)
                socket = webSocket
                socketNetwork = movingToNetwork
                movingTo = null
                AppLog.i(TAG, "Moved, keeping ${active.size} subscriptions")
                attempt = 0
                sessionId = frame.sessionId
                syncRequests?.trySend(Unit)
                // The network switched while the new socket was opened on the old one.
                if (onOtherNetwork()) networkSwitch.follow()
            } else {
                AppLog.i(TAG, "Connected, keepalive every ${frame.keepaliveSeconds ?: KEEPALIVE_SECONDS} s, subscribing to ${wanted.size}")
                sessionId = frame.sessionId
                retryMs = FIRST_RETRY_MS
                startSyncLoop()
            }
            silenceLimitMs = (frame.keepaliveSeconds ?: KEEPALIVE_SECONDS) * 1000L + KEEPALIVE_GRACE_MS
            startWatchdog(webSocket)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSE, null)
            synchronized(lock) {
                if (webSocket === movingTo) {
                    movingTo = null
                } else if (webSocket === socket) {
                    AppLog.w(TAG, "Closed by Twitch: $code")
                    // Twitch refused everything; trying again would only end the same way. A slow
                    // network that missed the ten seconds tries again.
                    if (code == UNUSED_CLOSE && wanted.all { it in refused }) {
                        AppLog.i(TAG, "Closed as unused, waiting for other subscriptions")
                        idle = true
                    }
                    scheduleReconnect()
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lock) {
                if (webSocket === movingTo) {
                    AppLog.w(TAG, "Moving failed", t)
                    movingTo = null
                } else if (webSocket === socket) {
                    AppLog.w(TAG, "Connection lost", t)
                    scheduleReconnect()
                }
            }
        }
    }

    private companion object {
        const val TAG = "EventSub"

        /** Twitch allows 10 to 600; the IRC server's PING comes about this often too. */
        const val KEEPALIVE_SECONDS = 300
        const val URL = "wss://eventsub.wss.twitch.tv/ws?keepalive_timeout_seconds=$KEEPALIVE_SECONDS"

        const val WELCOME_TIMEOUT_MS = 15_000L
        const val KEEPALIVE_GRACE_MS = 15_000L
        const val MAX_BACKOFF_MS = 60_000L
        const val FIRST_RETRY_MS = 30_000L
        const val MAX_RETRY_MS = 30 * 60_000L

        /** Twitch's limit per socket. */
        const val MAX_SUBSCRIPTIONS = 300

        /** OkHttp runs five requests to one host at a time; this leaves room for the chat's. */
        const val PARALLEL_REQUESTS = 3

        const val MESSAGES_REMEMBERED = 128
        const val NORMAL_CLOSE = 1000

        /** Twitch's close code for a socket without subscriptions. */
        const val UNUSED_CLOSE = 4003
    }
}
