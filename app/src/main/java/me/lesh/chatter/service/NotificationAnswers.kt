package me.lesh.chatter.service

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends the answers typed into notifications, one after the other in the order they were typed, and
 * keeps the broadcast each one came with open for as long as Android allows.
 *
 * Android takes an app for hanging once it holds such a broadcast for ten seconds, and connecting may
 * take longer. So the broadcast closes after [BROADCAST_OPEN_MS] and the answer goes on without it.
 * With [ChatService] off, Android freezes the process about ten seconds after its broadcast closed;
 * [MAX_WAIT_MS] ends before that, so the notification always learns how it went.
 */
class NotificationAnswers(
    private val scope: CoroutineScope,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    private val turn = Mutex()

    /**
     * Runs [send] with the time the answer has left, in ms. [closeBroadcast] is called once, when
     * [send] is done or Android would lose its patience.
     */
    fun send(closeBroadcast: () -> Unit, send: suspend (maxWaitMs: Long) -> Unit) {
        val typedAt = elapsed()
        val sending = scope.launch {
            // Android hands out the next broadcast once this one is closed, even if this answer still waits.
            turn.withLock { send((MAX_WAIT_MS - (elapsed() - typedAt)).coerceAtLeast(0)) }
        }
        scope.launch {
            withTimeoutOrNull(BROADCAST_OPEN_MS) { sending.join() }
            closeBroadcast()
        }
    }

    companion object {
        /** Well below ten seconds, which on Android 13 include the start of the process if the answer needs one. */
        const val BROADCAST_OPEN_MS = 6_000L

        /** How long an answer waits for its turn, the login, the connection and what Twitch says to it, all in all. */
        const val MAX_WAIT_MS = 15_000L
    }
}
