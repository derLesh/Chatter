package me.lesh.chatter.chat

import android.os.SystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.ModAction

/** [channel] sent its viewers to [target], both logins. [at] is on the clock of [Raids]. */
data class Raid(val channel: String, val target: String, val targetName: String, val at: Long)

/** Raids that left the user's channels, for whoever reads there and wants to go along. */
class Raids(
    /** Milliseconds that only run forward, also while the phone sleeps. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val latest = MutableStateFlow<Map<String, Raid>>(emptyMap())

    /**
     * Where each channel's mods started a raid to, which the mod log has a line about. Twitch reports
     * the raid itself only once the viewers are sent. Touched on the chat worker only.
     */
    private val startedByMods = HashMap<String, String>()

    fun onModAction(channel: String, action: ModAction) {
        when (action) {
            is ModAction.Raid -> startedByMods[channel] = action.target.login
            is ModAction.Unraid -> startedByMods.remove(channel)
            else -> Unit
        }
    }

    /** False if the mod log has told the chat about this raid. */
    fun onRaid(channel: String, event: EventSubEvent.Raided): Boolean {
        val raid = Raid(channel, event.targetLogin, event.targetName, clock())
        latest.update { it + (channel to raid) }
        return startedByMods.remove(channel) != raid.target
    }

    /** The raid to offer in [channel]'s chat, null once it is over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun offeredIn(channel: String): Flow<Raid?> = latest.map { it[channel] }.distinctUntilChanged().transformLatest { raid ->
        val left = if (raid == null) 0 else raid.at + OFFERED_MS - clock()
        if (left > 0) {
            emit(raid)
            delay(left.coerceAtLeast(SHORTEST_OFFER_MS))
        }
        emit(null)
    }

    /** Takes back the offer of [raid]: the user went along, or closed it. */
    fun settle(raid: Raid) = latest.update { if (it[raid.channel] == raid) it - raid.channel else it }

    fun forget(channel: String) {
        startedByMods.remove(channel)
        latest.update { it - channel }
    }

    fun clear() {
        startedByMods.clear()
        latest.value = emptyMap()
    }

    companion object {
        /** Long enough to notice on a phone lying next to the TV, and to find on opening the app a minute later. */
        const val OFFERED_MS = 120_000L

        /** For whoever opens the chat in the last seconds: a pill gone before the tap is worse than none. */
        const val SHORTEST_OFFER_MS = 10_000L
    }
}
