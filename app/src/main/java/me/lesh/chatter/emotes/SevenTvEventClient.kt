package me.lesh.chatter.emotes

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.lesh.chatter.badges.NamePaint
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.NetworkSwitch
import me.lesh.chatter.net.SevenTvActiveEmote
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.random.Random

/** A change to a 7TV emote set or user, pushed by the EventAPI. */
sealed interface SevenTvEvent {
    val actor: String?

    data class EmoteSetUpdate(
        val setId: String,
        override val actor: String?,
        val added: List<SevenTvActiveEmote>,
        val removed: List<SevenTvActiveEmote>,
        /** Old and new version of each renamed emote. */
        val renamed: List<Pair<SevenTvActiveEmote, SevenTvActiveEmote>>,
    ) : SevenTvEvent

    /** The channel switched to another emote set; [newSetName] is null where 7TV did not say it. */
    data class ActiveSetChanged(
        val userId: String,
        override val actor: String?,
        val newSetId: String?,
        val newSetName: String? = null,
    ) : SevenTvEvent

    /**
     * A badge 7TV described for someone in a joined channel. [EntitlementChanged] says who wears
     * it.
     */
    data class BadgeCreated(val id: String, val name: String, val tooltip: String) : SevenTvEvent {
        override val actor: String? get() = null
    }

    /** A paint 7TV described; like a badge, [EntitlementChanged] says who wears it. */
    data class PaintCreated(val paint: NamePaint) : SevenTvEvent {
        override val actor: String? get() = null
    }

    /** Someone started or stopped wearing the [cosmetic] [refId]. */
    data class EntitlementChanged(
        val twitchUserId: String,
        val refId: String,
        val worn: Boolean,
        val cosmetic: Cosmetic = Cosmetic.Badge,
        /** Finds the messages this person already sent; 7TV usually tells seconds after them. */
        val twitchLogin: String? = null,
    ) : SevenTvEvent {
        override val actor: String? get() = null
    }

    /** The cosmetics Chatter draws. */
    enum class Cosmetic { Badge, Paint }
}

/**
 * An EventAPI subscription: event type and condition. Emote sets and users are named by their 7TV
 * id; cosmetics are subscribed per Twitch channel, like Chatterino does.
 */
data class SevenTvSubscription(val type: String, val condition: Map<String, String>) {
    val isOfChannel: Boolean get() = condition["ctx"] == "channel"

    companion object {
        fun ofObject(type: String, id: String) = SevenTvSubscription(type, mapOf("object_id" to id))

        fun ofChannel(type: String, twitchChannelId: String) = SevenTvSubscription(
            type,
            mapOf("ctx" to "channel", "platform" to "TWITCH", "id" to twitchChannelId),
        )
    }
}

/**
 * Connection to wss://events.7tv.io/v3. [subscriptions] are sent again after every reconnect.
 *
 * The server sends heartbeats. The socket has no read timeout, since a channel can go hours without
 * an emote change, so a silent network change would leave a dead socket that never fails.
 * [startWatchdog] reconnects after two missed heartbeats, like the chat's watchdog.
 */
class SevenTvEventClient(
    private val sockets: WebSocket.Factory,
    private val scope: CoroutineScope,
    /** What the phone and app are doing, for the log when the connection drops. */
    private val situation: () -> String = { "" },
    /** Milliseconds that only run forward: the phone's own clock can be set back, and waits would hang. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    @Volatile private var connectedAt = 0L
    private val lock = Any()
    private var socket: WebSocket? = null
    private var wanted = false
    private var ready = false
    private var attempt = 0
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var subscriptions: Set<SevenTvSubscription> = emptySet()

    /** Those of [subscriptions] the current connection has; fewer where 7TV's limit is lower. */
    private var subscribed: Set<SevenTvSubscription> = emptySet()
    private var subscriptionLimit = Int.MAX_VALUE

    /** Subscriptions sent on the current connection that 7TV has not confirmed yet. */
    private var unconfirmed = 0

    /** The heartbeat interval from the last hello; a default until then. */
    @Volatile private var heartbeatMs = DEFAULT_HEARTBEAT_MS
    @Volatile private var lastActivity = 0L

    /** Retrying without a network cannot succeed; see [setNetwork]. */
    private var networkUp = true

    /** Android's handle of the default network, null while there is none or it is not known. */
    private var network: Long? = null

    /** The network [socket] was opened on, or a retry after it failed; null if it was not known then. */
    private var socketNetwork: Long? = null
    private val networkSwitch = NetworkSwitch(TAG, lock, scope, clock, ::onOtherNetwork, ::openAnew)

    private class Pending(val source: WebSocket, val event: SevenTvEvent)
    private val events = Channel<Pending>(512)

    /** Check at delivery too: the collector may already have taken an event when the socket closes. */
    suspend fun collectEvents(handle: (SevenTvEvent) -> Unit) {
        for (pending in events) synchronized(lock) {
            if (pending.source === socket) handle(pending.event)
        }
    }

    private var confirmationJob: Job? = null
    private val _catchUps = MutableStateFlow(0)
    /** Ask for changes missed before subscribing, also if 7TV never confirms the subscriptions. */
    val catchUps: StateFlow<Int> = _catchUps

    fun start() = synchronized(lock) {
        if (wanted) return@synchronized
        wanted = true
        // A channel without a set can gain one while there is nothing to subscribe to.
        if (subscriptions.isEmpty()) _catchUps.value++
        // During a reconnect's wait the job opens it; doing it here would skip the backoff.
        if (socket == null && networkUp && subscriptions.isNotEmpty() && reconnectJob?.isActive != true) open()
    }

    fun stop() = synchronized(lock) {
        wanted = false
        networkSwitch.cancel()
        closeSocket()
    }

    private fun closeSocket() {
        reconnectJob?.cancel()
        val ws = socket
        discardConnection()
        ws?.close(1000, null)
    }

    private fun discardConnection() {
        socket = null
        ready = false
        watchdogJob?.cancel()
        confirmationJob?.cancel()
        // Leave the whole buffer available for the next socket, even without a collector.
        while (events.tryReceive().isSuccess) Unit
    }

    /**
     * Network changes, as the chat connection gets them: the default [network] by Android's handle,
     * or null when there is none. Losing it stops retries; when it comes back or another one takes
     * over the connection starts over, since a socket from the old network is likely dead.
     */
    fun setNetwork(network: Long?) = synchronized(lock) {
        val up = network != null
        val cameBack = up && !networkUp
        networkUp = up
        this.network = network
        if (socketNetwork == null) socketNetwork = network
        if (!wanted) return@synchronized
        when {
            !up -> {
                networkSwitch.cancel()
                cancelSocket()
            }
            cameBack -> openAnew()
            onOtherNetwork() -> networkSwitch.follow()
        }
    }

    /** Whether the socket, or the retry waiting to open one after a failure, belongs to another network. */
    private fun onOtherNetwork() = (socket != null || reconnectJob?.isActive == true) && network != socketNetwork

    private fun openAnew() {
        attempt = 0
        cancelSocket()
        if (wanted && subscriptions.isNotEmpty()) open()
    }

    /** Ends it at once; its network is gone, so a close would only wait for an answer. */
    private fun cancelSocket() {
        reconnectJob?.cancel()
        val ws = socket
        discardConnection()
        ws?.cancel()
    }

    /**
     * Starts the connection over, for 7TV to tell everything again: it says who wears what only once
     * per connection.
     */
    fun startOver(clear: () -> Unit = {}) = synchronized(lock) {
        // No event can land between clearing the cache and retiring its socket.
        clear()
        if (socket == null) return@synchronized
        AppLog.i(TAG, "Starting over")
        closeSocket()
        open()
    }

    /**
     * Replaces the subscriptions; only the difference is sent. Leaving a channel's badges and paints
     * takes a new connection: 7TV goes on sending them after an unsubscribe.
     */
    fun setSubscriptions(new: Set<SevenTvSubscription>) = synchronized(lock) {
        val old = subscriptions
        subscriptions = new
        if (old != new) AppLog.d(TAG, "Subscriptions: ${new.size} (${(new - old).size} new, ${(old - new).size} dropped)")
        val ws = socket
        if (new.isEmpty()) {
            // With 7TV switched off a socket would only bring heartbeats.
            closeSocket()
        } else if (ws != null && ready) {
            val next = fitting(new, subscriptionLimit)
            val dropped = subscribed - next
            if (dropped.any { it.isOfChannel }) return@synchronized startOver()
            dropped.forEach { ws.send(subscriptionMessage(36, it)) }
            subscribe(ws, next - subscribed)
            subscribed = next
        } else if (wanted && networkUp && socket == null && reconnectJob?.isActive != true) {
            // During a reconnect's wait the job opens it; doing it here would skip the backoff.
            open()
        }
    }

    private fun subscribe(ws: WebSocket, added: Set<SevenTvSubscription>) {
        if (added.isEmpty()) return
        if (confirmationJob?.isActive != true) waitForConfirmation(ws)
        unconfirmed += added.size
        added.forEach { ws.send(subscriptionMessage(35, it)) }
    }

    private fun open() {
        AppLog.i(TAG, "Connecting to 7TV events")
        ready = false
        connectedAt = 0L
        unconfirmed = 0
        lastActivity = clock()
        val ws = sockets.newWebSocket(Request.Builder().url("wss://events.7tv.io/v3").build(), Listener())
        socket = ws
        socketNetwork = network
        startWatchdog(ws)
        waitForConfirmation(ws)
    }

    /** One fallback per wait. A late confirmation still covers changes up to that point. */
    private fun waitForConfirmation(ws: WebSocket) {
        confirmationJob = scope.launch {
            delay(10_000L)
            synchronized(lock) {
                if (socket === ws && confirmationJob === coroutineContext.job) {
                    confirmationJob = null
                    _catchUps.value++
                }
            }
        }
    }

    /**
     * Reconnects when [ws] has been silent for two heartbeat intervals (a default before the hello,
     * which also covers a socket that never greets us). Sleeps until the silence could be long
     * enough.
     */
    private fun startWatchdog(ws: WebSocket) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                val limit = 2 * heartbeatMs
                val silence = clock() - lastActivity
                if (silence >= limit) {
                    lost(ws, "no heartbeat for ${silence / 1000} s")
                    break
                }
                delay(limit - silence)
            }
        }
    }

    /** Only under [lock]. */
    private fun scheduleReconnect() {
        // setNetwork reconnects once the network is back.
        if (!wanted || !networkUp || reconnectJob?.isActive == true) return
        val delayMs = (1000L shl attempt.coerceAtMost(6)).coerceAtMost(60_000L) + Random.nextLong(0, 1000)
        attempt++
        AppLog.i(TAG, "Trying again in ${delayMs / 1000} s (attempt $attempt)")
        reconnectJob = scope.launch {
            delay(delayMs)
            synchronized(lock) {
                // A timer cancelled after its wait must not clear or skip the backoff of its successor.
                if (reconnectJob !== coroutineContext.job) return@launch
                // Cleared first: a socket that fails at once must be able to schedule the next try.
                reconnectJob = null
                if (wanted && networkUp && socket == null && subscriptions.isNotEmpty()) open()
            }
        }
    }

    /** [ws] is over; another is tried after a while. Nothing happens if [ws] was already replaced or closed on purpose. */
    private fun lost(ws: WebSocket, why: String, error: Throwable? = null) {
        synchronized(lock) {
            if (socket !== ws) return
            val connectedMs = connectedAt.takeIf { it > 0 }?.let { clock() - it }
            val held = if (connectedMs != null) "after ${connectedMs / 1000} s connected" else "before it greeted us"
            AppLog.w(TAG, "Connection lost: $why, $held", error)
            // Not on the hello: a connection 7TV drops right after it would be tried again every second.
            if (connectedMs != null && connectedMs >= STABLE_AFTER_MS) attempt = 0
            discardConnection()
            ws.cancel()
            scheduleReconnect()
        }
        AppLog.i(TAG, "Situation: ${situation()}")
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            synchronized(lock) {
                if (socket !== webSocket) return
                lastActivity = clock()
            }
            val msg = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            when ((msg["op"] as? JsonPrimitive)?.intOrNull) {
                1 -> synchronized(lock) {
                    // hello: (re)send all subscriptions
                    if (socket !== webSocket) return
                    heartbeatMs = heartbeatInterval(msg)
                    connectedAt = clock()
                    AppLog.i(TAG, "Connected, heartbeat every ${heartbeatMs / 1000} s, subscribing to ${subscriptions.size}")
                    ready = true
                    subscriptionLimit = subscriptionLimit(msg)
                    subscribed = fitting(subscriptions, subscriptionLimit)
                    subscribe(webSocket, subscribed)
                }
                0 -> dispatched(msg)?.let {
                    describe(it)?.let { message -> AppLog.d(TAG, message) }
                    val overflow = synchronized(lock) {
                        socket === webSocket && events.trySend(Pending(webSocket, it)).isFailure
                    }
                    // 7TV describes wearers only once per connection. Reconnect with the usual
                    // backoff to get them again and check for missed emote changes.
                    if (overflow) lost(webSocket, "event queue full")
                }
                2 -> AppLog.v(TAG, "Heartbeat")
                5 -> if (confirmsSubscription(msg)) synchronized(lock) {
                    if (socket === webSocket && unconfirmed > 0 && --unconfirmed == 0) {
                        confirmationJob?.cancel()
                        confirmationJob = null
                        _catchUps.value++
                    }
                }
                // Reconnect requested, end of stream.
                4, 7 -> lost(webSocket, "7TV asked to reconnect (op ${msg["op"]})")
            }
        }

        // Not onClosed, which only comes once Chatter closes its side too.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            lost(webSocket, "7TV closed it (code $code${reason.takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty()})")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            lost(webSocket, "it failed${response?.let { " (HTTP ${it.code})" }.orEmpty()}", t)
        }
    }

    companion object {
        private const val TAG = "SevenTvEvents"

        /** What changed, leaving who wears a badge or paint out of both logs and logcat. */
        private fun describe(event: SevenTvEvent): String? {
            val by = event.actor?.let { " by ${AppLog.user(it)}" }.orEmpty()
            return when (event) {
                is SevenTvEvent.EmoteSetUpdate -> "Emote set changed$by: " + listOfNotNull(
                    event.added.takeIf { it.isNotEmpty() }?.joinToString(prefix = "added ") { it.name },
                    event.removed.takeIf { it.isNotEmpty() }?.joinToString(prefix = "removed ") { it.name },
                    event.renamed.takeIf { it.isNotEmpty() }?.joinToString(prefix = "renamed ") { "${it.first.name} → ${it.second.name}" },
                ).joinToString("; ")
                is SevenTvEvent.ActiveSetChanged -> "A channel switched its emote set$by"
                is SevenTvEvent.BadgeCreated -> "Badge described: ${event.name}"
                is SevenTvEvent.PaintCreated -> "Paint described"
                is SevenTvEvent.EntitlementChanged -> null
            }
        }

        /** A connection held this long was a working one; the next loss starts the waits over. */
        private const val STABLE_AFTER_MS = 60_000L

        /** 7TV's interval so far, used until the hello says otherwise. */
        private const val DEFAULT_HEARTBEAT_MS = 30_000L

        /**
         * The heartbeat interval from a hello (op 1) in milliseconds, clamped so 0 cannot make the
         * watchdog spin and a huge value cannot disable it. Internal for tests.
         */
        internal fun heartbeatInterval(hello: JsonObject): Long =
            ((hello["d"] as? JsonObject)?.get("heartbeat_interval") as? JsonPrimitive)?.longOrNull
                ?.coerceIn(5_000L, 5 * 60_000L) ?: DEFAULT_HEARTBEAT_MS

        /** How many subscriptions a connection may have, from a hello (op 1); -1 means any number. */
        private fun subscriptionLimit(hello: JsonObject): Int =
            ((hello["d"] as? JsonObject)?.get("subscription_limit") as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: Int.MAX_VALUE

        /** Whether an ack (op 5) is for a subscription; 7TV confirms an unsubscribe the same way. */
        private fun confirmsSubscription(ack: JsonObject): Boolean =
            ((ack["d"] as? JsonObject)?.get("command") as? JsonPrimitive)?.contentOrNull == "SUBSCRIBE"

        /**
         * As many of [subscriptions] as [limit] allows, since 7TV ends a connection that asks for more.
         * Emotes come first. A channel's badges and paints count one more than they are: 7TV adds a
         * subscription of its own. Internal for tests.
         */
        internal fun fitting(subscriptions: Set<SevenTvSubscription>, limit: Int): Set<SevenTvSubscription> {
            val (ofChannels, ofObjects) = subscriptions.partition { it.isOfChannel }
            val fitting = ofObjects.take(limit).toMutableSet()
            var left = limit - fitting.size
            // In a fixed order, so the same channels stay in.
            ofChannels.groupBy { it.condition.getValue("id") }.toSortedMap().values.forEach { channel ->
                if (channel.size < left) {
                    fitting += channel
                    left -= channel.size + 1
                }
            }
            return fitting
        }

        /** The kinds 7TV gives its cosmetics, as Chatter draws them. */
        private val COSMETICS = mapOf("BADGE" to SevenTvEvent.Cosmetic.Badge, "PAINT" to SevenTvEvent.Cosmetic.Paint)

        private fun subscriptionMessage(op: Int, subscription: SevenTvSubscription) = buildJsonObject {
            put("op", op)
            putJsonObject("d") {
                put("type", subscription.type)
                putJsonObject("condition") { subscription.condition.forEach { (k, v) -> put(k, v) } }
            }
        }.toString()

        /**
         * The event in a dispatch (op 0), or null for one that cannot be read. Thrown out of the
         * listener, that would end the connection. Internal for tests.
         */
        internal fun dispatched(msg: JsonObject): SevenTvEvent? =
            runCatching { (msg["d"] as? JsonObject)?.let(::parseDispatch) }
                .onFailure { AppLog.w(TAG, "An event could not be read (${it.javaClass.simpleName})") }
                .getOrNull()

        /** Parses the `d` object of a dispatch (op 0). Internal for tests. */
        internal fun parseDispatch(d: JsonObject): SevenTvEvent? {
            val body = d["body"]?.jsonObject ?: return null
            val type = d["type"]?.jsonPrimitive?.contentOrNull
            // Cosmetics are about a person, not an emote set, and have no id of their own.
            when (type) {
                "cosmetic.create" -> return cosmetic(body)
                "entitlement.create" -> return entitlement(body, worn = true)
                "entitlement.delete" -> return entitlement(body, worn = false)
            }
            val id = body["id"]?.jsonPrimitive?.contentOrNull ?: return null
            val actor = body["actor"]?.let { it as? JsonObject }?.get("display_name")?.jsonPrimitive?.contentOrNull
            return when (type) {
                "emote_set.update" -> {
                    fun changes(key: String) = body[key]?.let { it as? JsonArray }.orEmpty()
                        .map { it.jsonObject }
                        .filter { it["key"]?.jsonPrimitive?.contentOrNull == "emotes" }
                    val added = changes("pushed").mapNotNull { emote(it["value"]) }
                    val removed = changes("pulled").mapNotNull { emote(it["old_value"]) }
                    val renamed = changes("updated").mapNotNull { c ->
                        val old = emote(c["old_value"]) ?: return@mapNotNull null
                        val new = emote(c["value"]) ?: return@mapNotNull null
                        (old to new).takeIf { old.name != new.name }
                    }
                    SevenTvEvent.EmoteSetUpdate(id, actor, added, removed, renamed)
                        .takeIf { added.isNotEmpty() || removed.isNotEmpty() || renamed.isNotEmpty() }
                }
                "user.update" -> {
                    // The active set lives in updated[key=connections].value[key=emote_set].
                    val setChange = body["updated"]?.let { it as? JsonArray }.orEmpty()
                        .map { it.jsonObject }
                        .filter { it["key"]?.jsonPrimitive?.contentOrNull == "connections" }
                        .flatMap { it["value"]?.let { v -> v as? JsonArray }.orEmpty() }
                        .map { it.jsonObject }
                        .firstOrNull { it["key"]?.jsonPrimitive?.contentOrNull == "emote_set" }
                        ?: return null
                    val newSet = setChange["value"]?.let { it as? JsonObject }
                    SevenTvEvent.ActiveSetChanged(
                        id,
                        actor,
                        newSetId = newSet?.get("id")?.jsonPrimitive?.contentOrNull,
                        newSetName = newSet?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                    )
                }
                else -> null
            }
        }

        /** `cosmetic.create`: a badge's picture and name, or how a paint is drawn. */
        private fun cosmetic(body: JsonObject): SevenTvEvent? {
            val obj = body["object"]?.let { it as? JsonObject } ?: return null
            val data = obj["data"]?.let { it as? JsonObject } ?: return null
            return when (COSMETICS[obj["kind"]?.jsonPrimitive?.contentOrNull]) {
                SevenTvEvent.Cosmetic.Badge -> badge(data)
                SevenTvEvent.Cosmetic.Paint -> NamePaint.parse(data)?.let { SevenTvEvent.PaintCreated(it) }
                null -> null
            }
        }

        private fun badge(data: JsonObject): SevenTvEvent? {
            val id = data["id"]?.jsonPrimitive?.contentOrNull ?: return null
            val name = data["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val tooltip = data["tooltip"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null } ?: name
            return SevenTvEvent.BadgeCreated(id, name, tooltip)
        }

        /**
         * `entitlement.create` / `.delete`: who wears a cosmetic. 7TV lists the wearer's accounts
         * on every platform; only the Twitch one matters here.
         */
        private fun entitlement(body: JsonObject, worn: Boolean): SevenTvEvent? {
            val obj = body["object"]?.let { it as? JsonObject } ?: return null
            val cosmetic = COSMETICS[obj["kind"]?.jsonPrimitive?.contentOrNull] ?: return null
            val refId = obj["ref_id"]?.jsonPrimitive?.contentOrNull ?: return null
            val twitch = obj["user"]?.let { it as? JsonObject }
                ?.get("connections")?.let { it as? JsonArray }.orEmpty()
                .map { it.jsonObject }
                .firstOrNull { it["platform"]?.jsonPrimitive?.contentOrNull == "TWITCH" } ?: return null
            val twitchId = twitch["id"]?.jsonPrimitive?.contentOrNull ?: return null
            val login = twitch["username"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null }
            return SevenTvEvent.EntitlementChanged(twitchId, refId, worn, cosmetic, login)
        }

        private fun emote(e: JsonElement?): SevenTvActiveEmote? =
            (e as? JsonObject)?.let { runCatching { AppJson.decodeFromJsonElement<SevenTvActiveEmote>(it) }.getOrNull() }
    }
}
