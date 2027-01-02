package me.lesh.chatter.irc

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.chat.ChatConnection
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.NetworkSwitch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.resume
import kotlin.random.Random

/**
 * State of the chat connection. [WaitingForNetwork]: the phone has no network, nothing is tried
 * until one is back.
 */
enum class ConnectionState { Disconnected, Connecting, WaitingForNetwork, Connected, AuthFailed }

/**
 * Waits up to [maxWaitMs] while the connection comes back, e.g. after the network dropped for a
 * moment or while a refused login is renewed. True once it is up; false at once when it was closed,
 * as nothing brings it back.
 */
suspend fun StateFlow<ConnectionState>.awaitConnected(maxWaitMs: Long): Boolean =
    withTimeoutOrNull(maxWaitMs) {
        first { it == ConnectionState.Connected || it == ConnectionState.Disconnected }
    } == ConnectionState.Connected

/**
 * One authenticated WebSocket to Twitch chat for reading and sending. Reconnects with exponential
 * backoff. Thread-safe.
 */
class IrcConnection(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    /** What the phone and app are doing, for the log when the connection drops; see `AppWatch.situation`. */
    private val situation: () -> String = { "" },
    /** Milliseconds that only run forward: the phone's own clock can be set back, and waits would hang. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    /** Join order after a connect, lower first; see [JoinQueue]. */
    joinRank: (String) -> Int = { 0 },
) : ChatConnection {
    private val lock = Any()

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state

    private val _confirmedJoins = MutableStateFlow<Set<String>>(emptySet())
    override val confirmedJoins: StateFlow<Set<String>> = _confirmedJoins

    // Never waited on, so the socket thread never blocks; ChatRepository is the only consumer.
    // Bounded, so a chat worker that cannot keep up costs a reconnect instead of all the memory.
    private val incoming = Channel<IrcMessage>(MAX_QUEUED)
    override val messages: Flow<IrcMessage> = incoming.receiveAsFlow()

    private val _pings = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /**
     * Twitch's PINGs, one about every five minutes however quiet the channels are. Each wakes the
     * phone and its radio, so what came due while the phone slept costs least right then: a wait
     * like [delay] stands still in deep sleep.
     */
    val pings: Flow<Unit> = _pings

    private var socket: WebSocket? = null
    private var credentials: Pair<String, String>? = null // login to token
    private val joined = LinkedHashSet<String>()
    private var wanted = false
    private var attempt = 0

    /** Twitch answered the last attempt, but with an error such as "too many requests". */
    private var turnedAway = false
    private var reconnectJob: Job? = null

    /** By [clock], when [reconnectJob] tries again. */
    private var reconnectAt = 0L
    private var watchdogJob: Job? = null
    private var handshakeJob: Job? = null
    private var joinJob: Job? = null
    private var probeJob: Job? = null
    private var probeAskedAt = 0L
    private var probeEndsAt = 0L
    private val joins = JoinQueue(clock, joinRank)
    @Volatile private var lastActivity = 0L
    private val traffic = Traffic(clock)
    // For the log when the connection drops: how far it got and what came last.
    @Volatile private var openedAt = 0L
    @Volatile private var connectedAt = 0L
    @Volatile private var linesThisConnection = 0
    @Volatile private var lastCommand: String? = null
    /**
     * Retrying without a network cannot succeed; a night in flight mode would be thousands of DNS
     * lookups. [setNetwork] reconnects when it is back.
     */
    private var networkUp = true

    /** Android's handle of the default network, null while there is none or it is not known. */
    private var network: Long? = null

    /** The network [socket] was opened on, or a retry after it failed; null if it was not known then. */
    private var socketNetwork: Long? = null
    private val networkSwitch = NetworkSwitch(TAG, lock, scope, clock, ::onOtherNetwork, ::startOver)

    /**
     * Whether Android validated internet access. Unvalidated networks (captive portals, a hotspot
     * without signal) are still tried, since some work without passing the check, but with the long
     * backoff; see [backoffMs].
     */
    private var networkValidated = true

    /**
     * Connects, or keeps the existing connection. A running session stays valid when the same user gets
     * a new token, which is then used on the next reconnect. One still logging in starts over: the token
     * it was opened with may be the one that ran out.
     */
    fun connect(login: String, token: String): Unit = synchronized(lock) {
        val userChanged = credentials?.first != login
        val tokenChanged = credentials?.second != token
        credentials = login to token
        wanted = true
        if (userChanged) {
            AppLog.i(TAG, if (login == ANONYMOUS_LOGIN) "Reading as a guest" else "Reading and writing with an account")
            closeSocket()
        } else if (tokenChanged && _state.value != ConnectionState.Connected) {
            closeSocket()
        }
        if (socket != null) return@synchronized
        // setNetwork connects once the network is back.
        if (networkUp) openSocket() else _state.value = ConnectionState.WaitingForNetwork
    }

    /** Reads without an account: Twitch accepts any justinfan name without password, read-only. */
    fun connectAnonymously() = connect(ANONYMOUS_LOGIN, token = "")

    fun disconnect(): Unit = synchronized(lock) {
        if (wanted) AppLog.i(TAG, "Disconnecting")
        wanted = false
        reconnectJob?.cancel()
        networkSwitch.cancel()
        closeSocket()
        _state.value = ConnectionState.Disconnected
    }

    /**
     * Network changes, with the default [network] by Android's handle or null when there is none.
     * Coming back or switching to another network reconnects right away, losing the network stops
     * retries, and a network that turns out to be validated ends a long backoff. A connected socket
     * goes too: nothing tells it that its network is gone, so it would sit silent for minutes.
     *
     * Android repeats capability callbacks for every signal change, so only changes of these two
     * values do anything.
     */
    fun setNetwork(network: Long?, validated: Boolean) {
        var lostConnection = false
        synchronized(lock) {
            val up = network != null
            val cameBack = up && !networkUp
            val wentAway = !up && networkUp
            val nowReachable = up && validated && !networkValidated
            networkUp = up
            networkValidated = validated
            this.network = network
            if (socketNetwork == null) socketNetwork = network
            if (cameBack) AppLog.i(TAG, "Network is back")
            if (wentAway) AppLog.i(TAG, "Network lost")
            if (nowReachable) AppLog.d(TAG, "Network has internet access")
            if (!wanted) return
            when {
                !up -> {
                    if (_state.value == ConnectionState.Connected) {
                        logLoss("the phone has no network")
                        lostConnection = true
                    }
                    reconnectJob?.cancel()
                    networkSwitch.cancel()
                    closeSocket()
                    _state.value = ConnectionState.WaitingForNetwork
                }
                // A socket from the old network is likely dead; start over on the new one.
                cameBack -> startOver()
                // Only while waiting between attempts; one in progress is left to finish.
                nowReachable && socket == null -> retryNow()
                onOtherNetwork() -> networkSwitch.follow()
            }
        }
        if (lostConnection) logSituation()
    }

    /** Whether the socket, or the retry waiting to open one after a failure, belongs to another network. */
    private fun onOtherNetwork() = (socket != null || reconnectJob?.isActive == true) && network != socketNetwork

    private fun startOver() {
        attempt = 0
        closeSocket()
        openSocket()
    }

    /**
     * Skips the backoff, for when the app is opened and would otherwise show "Connecting…" for up
     * to five minutes.
     */
    fun retryNow(): Unit = synchronized(lock) {
        if (!wanted || !networkUp || socket != null || _state.value == ConnectionState.Connected) return
        AppLog.i(TAG, "Skipping the wait after attempt $attempt, trying now")
        attempt = 0
        openSocket()
    }

    // While connecting, the JOINs are sent after the welcome; see onWelcome.
    override fun join(channel: String): Unit = synchronized(lock) {
        if (!isChannel(channel) || !joined.add(channel)) return
        AppLog.d(TAG, "Join ${AppLog.channel(channel)}")
        joins.add(channel)
        if (_state.value == ConnectionState.Connected) sendJoins()
    }

    override fun part(channel: String): Unit = synchronized(lock) {
        if (!isChannel(channel)) return
        AppLog.d(TAG, "Leave ${AppLog.channel(channel)}")
        joins.remove(channel)
        _confirmedJoins.update { it - channel }
        if (joined.remove(channel) && _state.value == ConnectionState.Connected) socket?.send("PART #$channel")
    }

    override fun sendMessage(login: String, channel: String, text: String, replyParentId: String?): Boolean {
        if (!isChannel(channel)) return false
        val tags = replyParentId?.let { "@reply-parent-msg-id=${IrcMessage.escapeTagValue(it)} " } ?: ""
        val clean = text.replace('\n', ' ').replace('\r', ' ')
        val problem = synchronized(lock) {
            when {
                // An account switch replaces these and the socket together.
                credentials?.first != login -> "another account is connected"
                _state.value != ConnectionState.Connected || socket?.send("${tags}PRIVMSG #$channel :$clean") != true -> "not connected"
                else -> null
            }
        }
        val what = (if (replyParentId != null) "a reply" else "a message") + " (${clean.length} characters)"
        if (problem == null) AppLog.d(TAG, "Sent $what in ${AppLog.channel(channel)}")
        else AppLog.w(TAG, "Could not send $what in ${AppLog.channel(channel)}: $problem")
        return problem == null
    }

    /**
     * Sends a PING and reconnects when nothing at all comes back in time. Any line counts as an
     * answer, so a busy chat proves itself before the PONG arrives.
     */
    override fun checkAlive() = probe("a sent message went unconfirmed", PROBE_TIMEOUT_MS)

    /**
     * [checkAlive] for when the app is opened. The watchdog's wait stands still while the phone
     * sleeps, so a connection that died meanwhile would look fine for up to six more minutes. One
     * that received something within [QUIET_MS] is left alone, so switching between apps costs nothing.
     */
    fun checkAliveIfQuiet(): Unit = synchronized(lock) {
        if (clock() - lastActivity >= QUIET_MS) probe("the app was opened", OPENED_PROBE_TIMEOUT_MS)
    }

    /**
     * Looks after the connection while [onScreen], as one can die without Android noticing. Whoever
     * looks at the chat should wait neither for the watchdog nor for a long backoff. A silent chat
     * costs one PING every [QUIET_MS], and nothing runs in the background.
     */
    suspend fun watchWhile(onScreen: Flow<Boolean>): Unit = onScreen.collectLatest { visible ->
        if (!visible) return@collectLatest
        // Before the first look, which would open the connection too but leave the long waits after it.
        retryNow()
        checkAliveIfQuiet()
        while (true) delay(checkOnScreen())
    }

    /** Returns how long to wait before the next look. */
    private fun checkOnScreen(): Long = synchronized(lock) {
        val quietFor = clock() - if (socket != null) lastActivity else openedAt
        if (quietFor < QUIET_MS) return QUIET_MS - quietFor
        if (socket != null) {
            probe("a quiet while on screen", ON_SCREEN_PROBE_TIMEOUT_MS)
        } else if (wanted && networkUp && !turnedAway) {
            openSocket()
        }
        return QUIET_MS
    }

    private fun probe(reason: String, timeoutMs: Long): Unit = synchronized(lock) {
        val ws = socket ?: return
        if (_state.value != ConnectionState.Connected) return
        val now = clock()
        val unanswered = probeJob?.isActive == true && lastActivity < probeAskedAt
        if (unanswered && probeEndsAt <= now + timeoutMs) return
        // A check that still waits needs no second PING, only the earlier end.
        if (!unanswered) {
            if (!ws.send("PING :$PROBE_TOKEN")) return
            probeAskedAt = now
        }
        AppLog.d(TAG, "Checking the connection: $reason")
        val askedAt = probeAskedAt
        probeEndsAt = now + timeoutMs
        probeJob?.cancel()
        probeJob = scope.launch {
            delay(minOf(timeoutMs, OPENED_PROBE_TIMEOUT_MS))
            if (timeoutMs > OPENED_PROBE_TIMEOUT_MS && lastActivity < askedAt) {
                withTimeoutOrNull(timeoutMs - OPENED_PROBE_TIMEOUT_MS) { anotherConnectionOpens() }
            }
            lost(ws, "no answer to a PING within ${(clock() - askedAt) / 1000} s after $reason", immediate = true) { lastActivity < askedAt }
        }
    }

    /**
     * Returns once a new connection to Twitch opens, and never if none does. It takes several round
     * trips, so where a PING is only slow, its answer comes first.
     */
    private suspend fun anotherConnectionOpens(): Unit = suspendCancellableCoroutine { opens ->
        val other = http.newWebSocket(
            CHAT,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.cancel()
                    opens.resume(Unit)
                }
            },
        )
        opens.invokeOnCancellation { other.cancel() }
    }

    private fun openSocket() {
        val (login, token) = credentials ?: return
        // While a wait for the next attempt runs, scheduleReconnect does nothing, so one left over
        // would keep this attempt's failure from ever being followed by another.
        reconnectJob?.cancel()
        turnedAway = false
        _state.value = ConnectionState.Connecting
        AppLog.i(TAG, "Connecting to Twitch chat (attempt ${attempt + 1}, internet ${if (networkValidated) "confirmed" else "not confirmed by Android"})")
        openedAt = clock()
        // Not that of the last socket, whose silence would count against this one.
        lastActivity = openedAt
        connectedAt = 0L
        linesThisConnection = 0
        lastCommand = null
        val ws = http.newWebSocket(CHAT, Listener(login, token))
        socket = ws
        socketNetwork = network
        startHandshakeTimeout(ws)
    }

    /**
     * Reconnects if Twitch does not answer the login with its welcome in time.
     *
     * The socket has no read timeout and OkHttp sends no pings, to keep traffic low. Once
     * connected, [startWatchdog] detects silence; before that, a network that dies mid-handshake
     * would leave a socket that neither fails nor answers.
     */
    private fun startHandshakeTimeout(ws: WebSocket) {
        handshakeJob?.cancel()
        handshakeJob = scope.launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            // The welcome may have come while this waited for the lock.
            lost(ws, NO_WELCOME) { _state.value != ConnectionState.Connected }
        }
    }

    /**
     * Sends the JOINs [joins] allows now and schedules the next batch. Called under [lock]. One
     * JOIN line can name many channels; each counts against the limit.
     */
    private fun sendJoins() {
        joinJob?.cancel()
        val ws = socket ?: return
        val batch = joins.take()
        if (batch.isNotEmpty()) {
            ws.send("JOIN " + batch.joinToString(",") { "#$it" })
            AppLog.d(TAG, "Sent JOIN for ${batch.joinToString { AppLog.channel(it) }}")
        }
        val due = joins.nextDueAt() ?: return
        joinJob = scope.launch {
            delay((due - clock()).coerceAtLeast(0))
            synchronized(lock) { if (socket === ws && _state.value == ConnectionState.Connected) sendJoins() }
        }
    }

    private fun closeSocket() {
        handshakeJob?.cancel()
        watchdogJob?.cancel()
        joinJob?.cancel()
        probeJob?.cancel()
        socket?.cancel()
        socket = null
        _confirmedJoins.value = emptySet()
    }

    /** Called under [lock]. */
    private fun scheduleReconnect(immediate: Boolean) {
        if (!wanted || reconnectJob?.isActive == true) return
        closeSocket()
        // setNetwork reconnects once the network is back.
        if (!networkUp) {
            AppLog.i(TAG, "Waiting for a network")
            _state.value = ConnectionState.WaitingForNetwork
            return
        }
        _state.value = ConnectionState.Connecting
        val delayMs = if (immediate) 0L else backoffMs(attempt, networkValidated) + Random.nextLong(0, 1000)
        attempt++
        AppLog.i(TAG, "Trying again in ${delayMs / 1000} s (attempt ${attempt + 1}${if (networkValidated) "" else ", internet not confirmed by Android, so waiting longer"})")
        reconnectAt = clock() + delayMs
        reconnectJob = scope.launch {
            delay(delayMs)
            // Cancelling does not stop it any more once it waits for the lock.
            synchronized(lock) { if (wanted && networkUp && socket == null) openSocket() }
        }
    }

    /**
     * Twitch sends a PING about every 5 minutes. Longer silence means the connection died
     * unnoticed, e.g. after a silent network switch.
     *
     * Sleeps until the silence could exceed the limit instead of polling, so a connected night
     * costs a handful of wakeups. Called under [lock].
     */
    private fun startWatchdog(ws: WebSocket) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && !lostIfSilent(ws)) delay(SILENCE_LIMIT_MS - (clock() - lastActivity))
        }
    }

    private fun lostIfSilent(ws: WebSocket): Boolean {
        val silence = clock() - lastActivity
        if (silence < SILENCE_LIMIT_MS) return false
        lost(ws, "no traffic for ${silence / 1000} s, the connection likely died unnoticed", immediate = true)
        return true
    }

    /**
     * Does what the waits here would have done by now, had they not stood still while the phone slept:
     * gives up a silent connection or a login without an answer, or tries again.
     */
    fun checkOverdue() {
        val ws = synchronized(lock) {
            if (socket == null && reconnectJob?.isActive == true && clock() >= reconnectAt) openSocket()
            socket
        } ?: return
        if (_state.value == ConnectionState.Connected) {
            lostIfSilent(ws)
        } else {
            lost(ws, NO_WELCOME, immediate = true) {
                _state.value != ConnectionState.Connected && clock() - openedAt >= HANDSHAKE_TIMEOUT_MS
            }
        }
    }

    /**
     * [ws] is over and the next attempt is scheduled. Nothing happens if another socket or a closed
     * connection already replaced it, or if [stillSo], asked under [lock], says no.
     */
    private fun lost(
        ws: WebSocket,
        why: String,
        error: Throwable? = null,
        immediate: Boolean = false,
        stillSo: () -> Boolean = { true },
    ) {
        synchronized(lock) {
            if (socket !== ws || !stillSo()) return
            logLoss(why, error)
            scheduleReconnect(immediate)
        }
        logSituation()
    }

    /** What the phone was doing. Most drops are the network or Android pausing the app, which this tells apart. */
    private fun logSituation() = AppLog.i(TAG, "Situation: ${situation()}")

    /** Why the connection dropped, how long it held and what came last. */
    private fun logLoss(why: String, error: Throwable? = null) {
        val now = clock()
        val held = if (connectedAt > 0) {
            "connected for ${duration(now - connectedAt)}, $linesThisConnection lines, " +
                "last traffic ${(now - lastActivity) / 1000} s ago${lastCommand?.let { " ($it)" }.orEmpty()}"
        } else {
            "never got connected, ${(now - openedAt) / 1000} s after starting"
        }
        AppLog.w(TAG, "Connection lost: $why; $held", error)
    }

    private inner class Listener(val login: String, val token: String) : WebSocketListener() {
        private fun isCurrent(ws: WebSocket) = synchronized(lock) { socket === ws }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!isCurrent(webSocket)) return
            lastActivity = clock()
            val tls = response.handshake?.let { ", ${it.tlsVersion.javaName}" }.orEmpty()
            AppLog.d(TAG, "Socket open after ${lastActivity - openedAt} ms (${response.protocol}$tls), logging in")
            webSocket.send("CAP REQ :twitch.tv/tags twitch.tv/commands")
            if (token.isNotEmpty()) webSocket.send("PASS oauth:$token")
            webSocket.send("NICK $login")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!isCurrent(webSocket)) return
            lastActivity = clock()
            // Walked instead of split; each message keeps referring to the frame (see IrcMessage).
            var start = 0
            while (start < text.length) {
                val end = text.indexOf("\r\n", start).let { if (it == -1) text.length else it }
                val lineStart = start
                start = end + 2
                if (end == lineStart) continue
                // PINGs are answered on the socket thread before any parsing.
                linesThisConnection++
                if (text.startsWith("PING", lineStart)) {
                    lastCommand = "PING"
                    webSocket.send("PONG" + text.substring(lineStart + 4, end))
                    AppLog.v(TAG, "PING answered")
                    _pings.tryEmit(Unit)
                    continue
                }
                val msg = IrcMessage.parse(text, lineStart, end) ?: continue
                lastCommand = msg.command
                traffic.count(msg)?.let { AppLog.d(TAG, it) }
                // Put together on the log's thread: the tags take a while, and this thread reads the socket.
                if (msg.command != "PRIVMSG") AppLog.v(TAG) { describe(msg) }
                when (msg.command) {
                    "001" -> onWelcome(webSocket)
                    "PONG" -> endCheck(webSocket)
                    "ROOMSTATE" -> msg.channel?.let { onJoined(webSocket, it) }
                    "RECONNECT" -> {
                        lost(webSocket, "Twitch asked to reconnect, e.g. for a server restart", immediate = true)
                    }
                    "NOTICE" -> {
                        val channel = msg.channel
                        // The msg-id names the kind of notice; the text can quote a name.
                        val where = channel?.let { " in ${AppLog.channel(it)}" }.orEmpty()
                        val says = msg.trailing?.let { AppLog.hidden(": $it") }.orEmpty()
                        AppLog.d(TAG, "Notice ${msg.tag("msg-id") ?: "without id"}$where$says")
                        if (channel == null && isAuthFailure(msg.trailing)) {
                            AppLog.w(TAG, "Twitch refused the login")
                            synchronized(lock) {
                                // Another account may have connected since; its login was not refused.
                                if (socket !== webSocket) return
                                wanted = false
                                networkSwitch.cancel()
                                closeSocket()
                                _state.value = ConnectionState.AuthFailed
                            }
                        }
                        // A suspended channel never answers its JOIN; retrying is pointless.
                        if (channel != null && msg.tag("msg-id") == "msg_channel_suspended") {
                            synchronized(lock) { joins.answered(channel) }
                        }
                    }
                }
                if (incoming.trySend(msg).isFailure) {
                    // Not reconnected at once: the queue has to empty first. The history after the
                    // reconnect brings what was dropped here.
                    lost(webSocket, "the chat fell $MAX_QUEUED messages behind")
                    return
                }
            }
        }

        /** Also ends the second connection the check may be opening. */
        private fun endCheck(webSocket: WebSocket): Unit = synchronized(lock) {
            if (socket === webSocket) probeJob?.cancel()
        }

        private fun onJoined(webSocket: WebSocket, channel: String): Unit = synchronized(lock) {
            joins.answered(channel)
            // Also comes for a channel left meanwhile, or with a changed chat mode.
            if (socket === webSocket && channel in joined && channel !in _confirmedJoins.value) _confirmedJoins.value += channel
        }

        private fun onWelcome(webSocket: WebSocket) {
            synchronized(lock) {
                // Disconnected or replaced by another account's socket since this line arrived.
                if (socket !== webSocket) return
                handshakeJob?.cancel()
                attempt = 0
                _state.value = ConnectionState.Connected
                connectedAt = clock()
                AppLog.i(TAG, "Connected ${connectedAt - openedAt} ms after starting, joining ${joined.size} channel(s)")
                joins.restart(joined)
                sendJoins()
                startWatchdog(webSocket)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            lost(webSocket, "Twitch closed it (code $code${reason.takeIf { it.isNotBlank() }?.let { ", \"$it\"" }.orEmpty()})")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lock) { if (socket === webSocket) turnedAway = response != null }
            // A socket closed on purpose fails with "Canceled"; only the current one is news.
            lost(webSocket, "it failed${response?.let { " (HTTP ${it.code} ${it.message})" }.orEmpty()}", t)
        }
    }

    /**
     * Counts what comes in and hands back a summary once a minute: one line per chat message would
     * push everything else out of the log.
     */
    private class Traffic(private val clock: () -> Long) {
        private val counts = HashMap<String, Int>()
        private val channels = HashSet<String>()
        private var since = clock()

        @Synchronized
        fun count(msg: IrcMessage): String? {
            counts.merge(msg.command, 1, Int::plus)
            msg.channel?.let(channels::add)
            val now = clock()
            if (now - since < SUMMARY_MS) return null
            val summary = counts.entries.sortedByDescending { it.value }.joinToString { "${it.value} ${it.key}" }
            val line = "Last ${(now - since) / 1000} s: $summary, in ${channels.size} channel(s)"
            counts.clear()
            channels.clear()
            since = now
            return line
        }
    }

    internal companion object {
        private const val TAG = "IrcConnection"
        private val CHAT = Request.Builder().url("wss://irc-ws.chat.twitch.tv:443").build()
        private const val SUMMARY_MS = 60_000L

        /**
         * Messages waiting for the chat worker. A busy channel sends about 50 a second, so this is
         * over a minute of it; each is a few hundred bytes, a few megabytes in all.
         */
        private const val MAX_QUEUED = 5_000

        private fun duration(millis: Long): String {
            val seconds = millis / 1000
            return when {
                seconds < 60 -> "$seconds s"
                seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
                else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
            }
        }

        /**
         * "← USERNOTICE in channel 2, msg-id=raid". The full log adds the tags, which name users;
         * a chat line's text never goes in. Internal for the benchmark.
         */
        internal fun describe(msg: IrcMessage): String {
            val where = msg.channel?.let { " in ${AppLog.channel(it)}" }.orEmpty()
            val kind = msg.tag("msg-id")?.let { ", msg-id=$it" }.orEmpty()
            val tags = msg.tags.takeIf { it.isNotEmpty() }
                ?.entries?.joinToString(";") { "${it.key}=${it.value}" }
                ?.let { AppLog.hidden(" [${it.take(400)}]") }
                .orEmpty()
            return "← ${msg.command}$where$kind$tags"
        }

        private val CHANNEL = Regex("^[a-z0-9_]{1,25}$")

        /**
         * Whether [channel] is a plain Twitch login. Last check before the name goes into an IRC
         * line, where a space, comma or line break would change the command.
         */
        internal fun isChannel(channel: String): Boolean {
            if (CHANNEL.matches(channel)) return true
            AppLog.w(TAG, "Refused a channel name that is not a Twitch login")
            return false
        }
        private const val ANONYMOUS_LOGIN = "justinfan12345"

        /**
         * Wait before the next attempt after [attempt] failures. Doubles up to 30 seconds, enough
         * for a dropped connection. If it keeps failing on a working network (login page, firewall)
         * the wait grows to five minutes, to spare the radio. Unvalidated networks get the long
         * wait from the start.
         */
        fun backoffMs(attempt: Int, validated: Boolean): Long {
            if (!validated) return (1000L shl attempt.coerceIn(0, 9)).coerceAtMost(MAX_BACKOFF_MS)
            if (attempt < PATIENT_AFTER) return (1000L shl attempt.coerceIn(0, 5)).coerceAtMost(SHORT_BACKOFF_MS)
            return (SHORT_BACKOFF_MS shl (attempt - PATIENT_AFTER + 1).coerceAtMost(4)).coerceAtMost(MAX_BACKOFF_MS)
        }

        private const val SHORT_BACKOFF_MS = 30_000L
        private const val MAX_BACKOFF_MS = 5 * 60_000L

        /** Failed attempts before the wait grows past [SHORT_BACKOFF_MS]; about five minutes. */
        private const val PATIENT_AFTER = 14

        /** How long Twitch has to answer the login. */
        private const val HANDSHAKE_TIMEOUT_MS = 20_000L
        private const val NO_WELCOME = "no welcome from Twitch within ${HANDSHAKE_TIMEOUT_MS / 1000} s"

        /** Silence after which a connected socket counts as dead. */
        private const val SILENCE_LIMIT_MS = 6 * 60_000L

        /** How long a PING from [checkAlive] may go unanswered. */
        private const val PROBE_TIMEOUT_MS = 5_000L

        /**
         * The same from [checkAliveIfQuiet], longer: a radio that slept takes seconds to wake up,
         * and replacing a slow connection takes longer than waiting for it.
         */
        private const val OPENED_PROBE_TIMEOUT_MS = 10_000L

        /**
         * The same from [checkOnScreen], longest of all: it asks again and again, and behind a full
         * download queue an answer can take that long while a new login would not get through at
         * all. A dead connection goes sooner, see [anotherConnectionOpens].
         */
        private const val ON_SCREEN_PROBE_TIMEOUT_MS = 30_000L

        /** Silence after which [checkAliveIfQuiet] and [checkOnScreen] ask. */
        private const val QUIET_MS = 30_000L

        private const val PROBE_TOKEN = "chatter"

        private fun isAuthFailure(text: String?) = text != null &&
            (
                text.contains("authentication failed", ignoreCase = true) ||
                    text.contains("Improperly formatted auth", ignoreCase = true)
                )
    }
}
