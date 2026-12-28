package me.lesh.chatter.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Tells whether the phone is really without a network. Android reports the default network as lost
 * even when mobile data takes over from Wi-Fi a moment later, and a connection may already be on
 * the one that takes over. At the loss itself Android still names the lost network as the current one.
 */
class NetworkLoss(private val scope: CoroutineScope, private val onNoNetwork: () -> Unit) {
    private var waiting: Job? = null

    @Synchronized
    fun lost() {
        waiting?.cancel()
        waiting = scope.launch {
            delay(TAKEOVER_MS)
            synchronized(this@NetworkLoss) {
                // It may have been cancelled while it waited for the lock.
                if (isActive) onNoNetwork()
            }
        }
    }

    @Synchronized
    fun available() {
        waiting?.cancel()
    }

    companion object {
        /** Another network was reported up to 0.3 s after the loss on the emulator. */
        const val TAKEOVER_MS = 1_000L
    }
}
