package me.lesh.chatter.irc

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Connects again after Twitch chat refused the login, which closes the connection for good. Chat
 * can refuse a login that still works, so whether it is over is up to [renewLogin].
 */
class RefusedLogin(
    private val state: StateFlow<ConnectionState>,
    /** Gets a working token; false when the login is over. */
    private val renewLogin: suspend () -> Boolean,
    private val connect: () -> Unit,
) {
    /** Answers every refusal, waiting longer each time while they go on. */
    suspend fun watch(): Nothing {
        while (true) {
            state.first { it == ConnectionState.AuthFailed }
            var wait = FIRST_WAIT_MS
            do {
                // Meanwhile the user may have disconnected, or another account taken over.
                if (renewLogin() && state.value == ConnectionState.AuthFailed) connect()
                delay(wait)
                wait = (wait * 2).coerceAtMost(LONGEST_WAIT_MS)
            } while (state.first { it != ConnectionState.Connecting } == ConnectionState.AuthFailed)
        }
    }

    companion object {
        const val FIRST_WAIT_MS = 5_000L
        const val LONGEST_WAIT_MS = 5 * 60_000L
    }
}
