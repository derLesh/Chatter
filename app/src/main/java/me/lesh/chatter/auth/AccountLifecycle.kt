package me.lesh.chatter.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.RefusedLogin
import me.lesh.chatter.util.runCatchingCancellable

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
     * guest or the logout follows, so an answer they still wait for is dropped. What they stored
     * before stays until the next account's loads replace it, and loads started elsewhere, such as
     * a reload the user asked for, go on.
     */
    fun loadFor(userId: String, loads: CoroutineScope)

    /** Nobody reads any more. */
    fun loggedOut()

    /** Deletes what is kept for accounts the user took off the phone; false if any deletion fails. */
    suspend fun forget(userIds: Set<String>): Boolean

    /** Hands what was stored before it had an owner to the accounts in [userIds]. */
    suspend fun adoptOwnerless(userIds: List<String>)
}

/**
 * Follows the login through its states for everything bound to an account: the chat connection,
 * what each account loads and leaves behind, the renewal of its token, and the deletion of an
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
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
) {
    fun start() {
        scope.launch { followLogin() }
        scope.launch { renewBeforeExpiry() }
        scope.launch {
            RefusedLogin(connection, renewLogin = { auth.refresh() }, connect = connector::connectUnlessClosedByUser).watch()
        }
        // Only an account the user took off the phone loses its data. One whose login ended keeps
        // it: the whispers are stored nowhere else.
        scope.launch {
            var wait = RETRY_FIRST_MS
            while (true) {
                val gone = auth.removed.first { it.isNotEmpty() }
                val deleted = runCatchingCancellable {
                    auth.deleteRemoved(gone, bound)
                }.getOrDefault(false)
                if (deleted) {
                    wait = RETRY_FIRST_MS
                } else {
                    retryDelay(wait)
                    wait = (wait * 2).coerceAtMost(RETRY_MAX_MS)
                }
            }
        }
    }

    /**
     * Keeps handing ownerless inbox entries to the accounts on the phone, for as long as the app
     * runs. Called once [AuthRepository.restore] is done, so the list is the real one.
     */
    suspend fun adoptOwnerlessData() {
        auth.knownUserIds.collect { bound.adoptOwnerless(it) }
    }

    /** Logs the active account out. */
    suspend fun logout() {
        connector.disconnect()
        try {
            auth.logout()
        } finally {
            // Another account may have taken over and needs the connection the logout closed.
            connector.connect()
        }
    }

    /** Logs one account out, active or not, or removes one whose login ended. */
    suspend fun remove(userId: String) {
        val disconnected = userId == auth.account?.userId
        if (disconnected) connector.disconnect()
        var completed = false
        try {
            auth.remove(userId)
            completed = true
        } finally {
            // A failed write must not leave the active account disconnected; success reconnects below.
            if (disconnected && !completed) connector.connect()
        }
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

    /** Renews the access token shortly before it expires. */
    private suspend fun renewBeforeExpiry() {
        auth.state.collectLatest { state ->
            if (state is AuthState.LoggedIn && state.account.refreshToken != null) {
                delay((state.account.expiresAt - clock() - RENEW_BEFORE_MS).coerceAtLeast(0))
                auth.refresh(state.account)
            }
        }
    }

    private companion object {
        const val RENEW_BEFORE_MS = 10 * 60_000L
        const val RETRY_FIRST_MS = 30_000L
        const val RETRY_MAX_MS = 5 * 60_000L
    }
}
