package me.lesh.chatter.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.lesh.chatter.debug.AppLog

/**
 * Moves a socket to the network that took over. A socket stays on the network it was opened on, so
 * after a switch from Wi-Fi to mobile data it goes silent without failing. Android can report the
 * new network before the old one is lost, or not report the loss at all, so the owner tells a
 * switch apart by the network's handle.
 *
 * Every new connection joins or subscribes again, so a network that flaps waits [GAP_MS] between
 * rounds. All functions are called under [lock].
 */
class NetworkSwitch(
    private val tag: String,
    private val lock: Any,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /** Whether the socket, or the retry waiting to open one, still belongs to another network. */
    private val onOtherNetwork: () -> Boolean,
    private val startOver: () -> Unit,
) {
    private var lastAt: Long? = null
    private var waiting: Job? = null

    /** Starts over now, or once the gap since the last switch has passed. */
    fun follow() {
        if (waiting?.isActive == true) return
        val waitMs = lastAt?.let { it + GAP_MS - clock() } ?: 0L
        if (waitMs <= 0) return switch()
        AppLog.i(tag, "Network switched, starting over in ${(waitMs + 999) / 1000} s")
        waiting = scope.launch {
            delay(waitMs)
            // isActive again under the lock: the job may have been cancelled while it waited for it.
            synchronized(lock) { if (isActive && onOtherNetwork()) switch() }
        }
    }

    fun cancel() {
        waiting?.cancel()
    }

    private fun switch() {
        AppLog.i(tag, "Network switched, starting over")
        lastAt = clock()
        startOver()
    }

    private companion object {
        /** Also how long Android keeps the previous network after a switch, so a waiting socket still delivers. */
        const val GAP_MS = 30_000L
    }
}
