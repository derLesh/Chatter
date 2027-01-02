package me.lesh.chatter.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import me.lesh.chatter.eventsub.ModAction

/**
 * Chatters seen timed out or banned where the user moderates, so their card can offer to lift it.
 * IRC's CLEARCHAT and EventSub's `channel.moderate` report them. Only EventSub tells of one lifted,
 * so a message from the chatter counts as proof too. Twitch tells only the broadcaster who is
 * banned, so after a restart nothing is known; kept in memory only, as it belongs to the session.
 * Touched on the chat worker only.
 */
class PenalizedChatters(private val now: () -> Long = System::currentTimeMillis) {
    /** Those the user gave, to take back. */
    val given = GivenPenalties(now)

    private val _penalties = MutableStateFlow<Map<String, Map<String, Penalty>>>(emptyMap())

    /** Per channel, by lowercase login. A timeout that ran out stays until replaced; check its end. */
    val penalties: StateFlow<Map<String, Map<String, Penalty>>> = _penalties

    fun timedOut(channel: String, login: String, seconds: Long) = put(channel, login, Penalty.TimedOut.startingAt(now(), seconds))

    fun banned(channel: String, login: String) = put(channel, login, Penalty.Banned)

    /** A mod lifted [login]'s timeout or ban, or [login] wrote, which they could not have otherwise. */
    fun lifted(channel: String, login: String) {
        // Asked for every message, so nothing is allocated while nobody in the channel is penalized.
        val inChannel = _penalties.value[channel] ?: return
        val key = login.lowercase()
        if (key !in inChannel) return
        _penalties.update { all ->
            val rest = all[channel].orEmpty() - key
            if (rest.isEmpty()) all - channel else all + (channel to rest)
        }
    }

    fun isBanned(channel: String, login: String): Boolean = _penalties.value[channel]?.get(login.lowercase()) == Penalty.Banned

    /** What EventSub reported; [byUser] if the active account did it, here or elsewhere. */
    fun onModAction(channel: String, action: ModAction, byUser: Boolean) {
        when (action) {
            is ModAction.Timeout -> {
                // Twitch times out nobody who is banned, and EventSub would have told of an unban: IRC was
                // faster with the ban, and this is the timeout before it.
                if (isBanned(channel, action.target.login)) return
                timedOut(channel, action.target.login, action.seconds.toLong())
                given.reported(channel, action.target.login, action.seconds.toLong(), PenaltySource.EventSub, byUser)
            }
            is ModAction.Ban -> {
                banned(channel, action.target.login)
                given.reported(channel, action.target.login, seconds = null, PenaltySource.EventSub, byUser)
            }
            is ModAction.Untimeout -> lifted(channel, action.target.login)
            is ModAction.Unban -> lifted(channel, action.target.login)
            else -> Unit
        }
    }

    fun forget(channel: String) {
        given.forget(channel)
        _penalties.update { it - channel }
    }

    /** [given] stays: while the channels are joined again nothing is moderated, and an undo may still be on offer. */
    fun keepOnly(channels: Set<String>) =
        _penalties.update { all -> if (all.keys.all { it in channels }) all else all.filterKeys { it in channels } }

    fun clear() {
        given.clear()
        _penalties.value = emptyMap()
    }

    private fun put(channel: String, login: String, penalty: Penalty) = _penalties.update { all ->
        val at = now()
        // The latest last, so the oldest goes first once a wave of bans fills it.
        val next = LinkedHashMap<String, Penalty>()
        all[channel]?.forEach { (key, known) -> if (known !is Penalty.TimedOut || known.until > at) next[key] = known }
        val key = login.lowercase()
        next.remove(key)
        next[key] = penalty
        if (next.size > MAX_PER_CHANNEL) next.remove(next.keys.first())
        all + (channel to next)
    }

    private companion object {
        const val MAX_PER_CHANNEL = 200
    }
}
