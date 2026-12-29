package me.lesh.chatter.irc

import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.auth.AuthState

/**
 * Opens the chat connection for whoever [auth] says is reading, and keeps it closed once the user
 * closed it: Disconnect in the notification, or closing with the app. Token renewals, an account
 * taking over, refused logins and the background service starting then leave it closed, while the
 * process lives on; only an explicit [connect] (opening the app, a reply from a notification, a
 * planned message) opens it again.
 */
class ChatConnector(
    private val irc: IrcConnection,
    private val auth: StateFlow<AuthState>,
) {
    private val lock = Any()
    private var closedByUser = false

    /** Whose login was followed last; null for a guest or nobody. */
    private var following: String? = null

    /** Opens the connection for the account or guest, also after the user closed it. Safe to call repeatedly. */
    fun connect(): Unit = synchronized(lock) {
        closedByUser = false
        open(auth.value)
    }

    /** Like [connect], but leaves a connection the user closed closed. */
    fun connectUnlessClosedByUser(): Unit = synchronized(lock) {
        if (!closedByUser) open(auth.value)
    }

    /**
     * Follows the login, called with every state in order: a renewed token is only used on the next
     * reconnect and opens nothing that was closed, another account replaces the socket, and logging
     * out closes it.
     */
    fun follow(state: AuthState): Unit = synchronized(lock) {
        val before = following
        following = (state as? AuthState.LoggedIn)?.account?.userId
        val closedMeanwhile = following != null && following == before && irc.state.value == ConnectionState.Disconnected
        when (state) {
            is AuthState.LoggedIn, AuthState.Guest -> if (!closedByUser && !closedMeanwhile) open(state)
            AuthState.LoggedOut -> irc.disconnect()
            AuthState.Loading -> Unit
        }
    }

    /** Closes the connection until the next [connect]. */
    fun closeByUser(): Unit = synchronized(lock) {
        closedByUser = true
        irc.disconnect()
    }

    /** Closes the connection; the next login opens it again, e.g. on logout or without channels. */
    fun disconnect() = irc.disconnect()

    private fun open(state: AuthState) {
        when (state) {
            is AuthState.LoggedIn -> irc.connect(state.account.login, state.account.token)
            AuthState.Guest -> irc.connectAnonymously()
            AuthState.LoggedOut, AuthState.Loading -> Unit
        }
    }
}
