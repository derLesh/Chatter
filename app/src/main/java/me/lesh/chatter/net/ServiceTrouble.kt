package me.lesh.chatter.net

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Reports once per run when an outside service cannot be reached, so missing badges or history get
 * one note on screen instead of none. A service that answers again may be reported again; see
 * [reachable].
 */
class ServiceTrouble {
    private val told = ConcurrentHashMap.newKeySet<String>()

    private val _unreachable = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** The display name of a service the first time it does not answer. */
    val unreachable: SharedFlow<String> = _unreachable

    fun report(service: String) {
        // With no window to tell it, the next failure does.
        if (_unreachable.subscriptionCount.value > 0 && told.add(service)) _unreachable.tryEmit(service)
    }

    fun reachable(service: String) {
        told.remove(service)
    }

    companion object {
        const val TWITCH = "Twitch"
        const val CHATTERINO = "Chatterino"
        const val FFZ = "FrankerFaceZ"
        const val CHATTER_API = "api.lesh.me"
    }
}
