package me.lesh.chatter.auth

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.RefusedLogin

/**
 * What belongs to the account that is reading. [AccountLifecycle] says when an account comes and
 * goes; a renewed token of the same account is neither.
 */
internal interface AccountBound {
    /** Another account takes over: what was loaded for the previous one goes, right before [enter]. */
    fun leave()

    /**
     * [userId] reads from now on, null for a guest. What every reader needs is launched in [loads],
     * so a load waiting for the network holds up nothing else.
     */
    fun enter(userId: String?, loads: CoroutineScope)

    /**
     * Loads what only [userId] uses, in [loads]. These loads are cancelled when another account, a
     * guest or the logout follows, so an answer they still wait for is dropped. Loads started
     * elsewhere, such as a reload the user asked for, go on.
     */
    fun loadFor(userId: String, loads: CoroutineScope)

    /** Nobody reads any more. */
    fun loggedOut()

    /** Deletes what is kept for accounts the user took off the phone. */
    suspend fun forget(userIds: Set<String>)

    /** Hands what was stored before it had an owner to the accounts in [userIds]. */
    suspend fun adoptOwnerless(userIds: List<String>)
}

/**
 * Follows the login through its states for everything bound to an account: the chat connection,
 * what each account loads and leaves behind, the renewal of every login, and the deletion of an
 * account's data once the user took it off the phone.
 */
internal class AccountLifecycle(
    private val auth: AuthRepository,
    private val connector: ChatConnector,
    /** The chat connection's state, to answer a refused login. */
    private val connection: StateFlow<ConnectionState>,
    private val bound: AccountBound,
    private val scope: CoroutineScope,
    /** Epoch milliseconds, like [Account.expiresAt]. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** Milliseconds that count on while the phone sleeps. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    fun start() {
        scope.launch { followLogin() }
        scope.launch { keepLogins() }
        scope.launch { auth.saveUnsaved() }
        scope.launch {
            RefusedLogin(connection, renewLogin = { auth.refresh() }, connect = connector::connectUnlessClosedByUser).watch()
        }
        // Only an account the user took off the phone loses its data. One whose login ended keeps
        // it: the whispers are stored nowhere else.
        scope.launch {
            auth.removed.filter { it.isNotEmpty() }.collect { gone ->
                bound.forget(gone)
                auth.dataDeleted(gone)
            }
        }
        scope.launch { checkLogins() }
    }

    /**
     * Keeps handing ownerless inbox entries to the accounts on the phone, for as long as the app
     * runs. Called once [AuthRepository.restore] is done, so the list is the real one.
     */
    suspend fun adoptOwnerlessData() {
        auth.knownUserIds.collect { bound.adoptOwnerless(it) }
    }

    /**
     * Asks Twitch about every login at start and every hour, which it demands of apps that keep one:
     * https://dev.twitch.tv/docs/authentication/validate-tokens/. The chat stays connected after a
     * login was disconnected on twitch.tv, so nothing else would notice.
     */
    private suspend fun checkLogins() {
        val askedAt = HashMap<String, Long>()
        while (true) {
            val accounts = auth.accounts.first { it.isNotEmpty() }
            askedAt.keys.retainAll(accounts.mapTo(HashSet()) { it.token })
            for (account in accounts) {
                // Nothing gets through, all night in flight mode.
                connection.first { it != ConnectionState.WaitingForNetwork }
                val now = elapsed()
                if (askedAt[account.token]?.let { now - it < CHECK_EVERY_MS } == true) continue
                // Out of use, it just runs out, and [keepLogins] renews it when it has to: each renewal
                // risks the login.
                if (account.refreshToken != null && account.expiresAt <= clock()) continue
                if (auth.check(account)) askedAt[account.token] = now
            }
            // In steps, as the wait stands still while the phone sleeps.
            delay(CHECK_STEP_MS)
        }
    }

    /** Logs the active account out. */
    suspend fun logout() {
        connector.disconnect()
        auth.logout()
        // Another account may have taken over and needs the connection the logout closed.
        connector.connect()
    }

    /** Logs one account out, active or not, or removes one whose login ended. */
    suspend fun remove(userId: String) {
        if (userId == auth.account?.userId) connector.disconnect()
        auth.remove(userId)
        connector.connect()
    }

    private suspend fun followLogin(): Nothing = coroutineScope {
        val collector = coroutineContext.job
        var userId: String? = null
        // The active account's own loads. A supervisor, so one that fails takes neither the others
        // nor this collector along.
        var accountLoads: Job? = null
        fun endAccountLoads() {
            accountLoads?.cancel()
            accountLoads = null
        }
        auth.state.collect { state ->
            // First, in the order the logins come: a logout closes what the previous login opened.
            connector.follow(state)
            when (state) {
                is AuthState.LoggedIn -> if (state.account.userId != userId) {
                    endAccountLoads()
                    // An account switch: the loaded block list, mentions and whispers belong to the
                    // previous account.
                    if (userId != null) bound.leave()
                    val id = state.account.userId
                    userId = id
                    bound.enter(id, loads = this)
                    val loads = SupervisorJob(collector).also { accountLoads = it }
                    bound.loadFor(id, CoroutineScope(coroutineContext + loads))
                }
                AuthState.Guest -> {
                    // Only reachable from the login screen, so there is no account state to undo.
                    endAccountLoads()
                    userId = null
                    bound.enter(null, loads = this)
                }
                AuthState.LoggedOut -> {
                    endAccountLoads()
                    userId = null
                    bound.loggedOut()
                }
                AuthState.Loading -> Unit
            }
        }
    }

    /**
     * Renews the login of every account in time, active or not, and asks Twitch about those that
     * should be over; see [LoginTimes.nextCheck].
     */
    private suspend fun keepLogins() {
        combine(
            auth.accounts,
            auth.state.map { (it as? AuthState.LoggedIn)?.account?.userId },
            // Of the states only these two matter, or each reconnect would start the wait for a retry over.
            connection.map { state -> state.takeIf { it == ConnectionState.Connected || it == ConnectionState.WaitingForNetwork } }
                .distinctUntilChanged(),
            ::Triple,
        ).distinctUntilChanged().collectLatest { (accounts, activeId, state) ->
            // Nothing gets through, all night in flight mode. The network coming back starts this over.
            if (state == ConnectionState.WaitingForNetwork) return@collectLatest
            val connected = state == ConnectionState.Connected
            fun nextCheck(account: Account) = LoginTimes.nextCheck(account, account.userId == activeId, connected, clock())
            var retryWait = RETRY_FIRST_MS
            while (true) {
                val next = accounts.mapNotNull(::nextCheck).minOrNull() ?: break
                val left = next - clock()
                if (left > 0) {
                    // In steps, as the wait stands still while the phone sleeps.
                    delay(left.coerceAtMost(LONGEST_WAIT_MS))
                    continue
                }
                accounts.filter { account -> nextCheck(account)?.let { it <= clock() } == true }
                    .sortedByDescending { it.userId == activeId }
                    .forEach {
                        // A renewal outlives being cancelled, which must not start the next one.
                        currentCoroutineContext().ensureActive()
                        auth.refresh(it)
                    }
                // A renewed login changes the accounts, which starts this over. Still here, one failed.
                delay(retryWait)
                retryWait = (retryWait * 2).coerceAtMost(LONGEST_WAIT_MS)
            }
        }
    }

    private companion object {
        const val CHECK_EVERY_MS = 60 * 60_000L
        const val CHECK_STEP_MS = 10 * 60_000L
        const val RETRY_FIRST_MS = 30_000L
        const val LONGEST_WAIT_MS = 15 * 60_000L
    }
}
