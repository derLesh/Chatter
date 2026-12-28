package me.lesh.chatter.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import me.lesh.chatter.eventsub.EventSubEvent

/**
 * Chatters a mod or Twitch flagged, where the user moderates. EventSub reports a monitored
 * chatter's message apart from IRC, and either can come first, so the mark goes onto the message by
 * its id: at once if IRC brought it already, otherwise when it does, without holding it back. A
 * restricted chatter's messages never come over IRC, so they are added from EventSub. Twitch has no
 * way to ask for a chatter's status, so what the card shows is what was seen since the start.
 * Touched on the chat worker only.
 */
class SuspiciousChatters(
    private val buffers: MessageBuffers,
    private val builder: MessageBuilder,
    /** Adds a restricted chatter's message, unless the mute list or a rule hides it. */
    private val addWithheld: (ChatItem) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _flagged = MutableStateFlow<Map<String, Map<String, Suspicion>>>(emptyMap())

    /** Per channel, by lowercase login. */
    val flagged: StateFlow<Map<String, Map<String, Suspicion>>> = _flagged

    /** Marks of messages IRC has not brought yet, by message id. */
    private val waiting = LinkedHashMap<String, Suspicion>()

    fun onMessage(channel: String, event: EventSubEvent.SuspiciousMessage) {
        remember(channel, event.login, event.suspicion)
        if (buffers.update(channel, event.messageId) { it.copy(suspicion = event.suspicion) }) return
        if (event.suspicion.status == LowTrust.Restricted) {
            addWithheld(withheld(channel, event))
            return
        }
        waiting[event.messageId] = event.suspicion
        if (waiting.size > MAX_WAITING) waiting.remove(waiting.keys.first())
    }

    /** [item] as IRC brought it, with the mark EventSub sent before it. */
    fun marked(item: ChatItem): ChatItem {
        if (waiting.isEmpty()) return item
        val suspicion = waiting.remove(item.id) ?: return item
        return item.copy(suspicion = suspicion)
    }

    /** A mod, the user or another, set [login]'s status. */
    fun onChanged(channel: String, login: String, status: LowTrust) {
        val key = login.lowercase()
        val known = _flagged.value[channel]?.get(key)
        remember(channel, login, (known ?: Suspicion(status)).copy(status = status, markedByMod = status != LowTrust.Off))
    }

    fun forget(channel: String) = _flagged.update { it - channel }

    /** A mod no more: the marks there go, and with them the messages only mods got. */
    fun keepOnly(channels: Set<String>) {
        _flagged.update { all -> if (all.keys.all { it in channels }) all else all.filterKeys { it in channels } }
        buffers.changeAll { item ->
            when {
                item.suspicion == null || item.channel in channels -> item
                item.suspicion.status == LowTrust.Restricted -> null
                else -> item.copy(suspicion = null)
            }
        }
    }

    fun clear() {
        _flagged.value = emptyMap()
        waiting.clear()
    }

    private fun remember(channel: String, login: String, suspicion: Suspicion) = _flagged.update { all ->
        val inChannel = all[channel].orEmpty()
        val key = login.lowercase()
        if (inChannel[key] == suspicion) return@update all
        // The latest last, so the oldest goes first once a raid of new accounts fills it.
        val next = LinkedHashMap(inChannel).apply {
            remove(key)
            put(key, suspicion)
            if (size > MAX_PER_CHANNEL) remove(keys.first())
        }
        all + (channel to next)
    }

    private fun withheld(channel: String, event: EventSubEvent.SuspiciousMessage) = builder.buildFetched(
        channel = channel,
        channelId = event.channelId,
        id = event.messageId,
        login = event.login,
        displayName = event.displayName,
        userId = event.userId.ifEmpty { null },
        text = event.text,
        emotesTag = emotesTag(event.fragments),
        timestamp = now(),
    ).copy(suspicion = event.suspicion)

    private companion object {
        /** IRC and EventSub bring a message within seconds of each other. */
        const val MAX_WAITING = 128

        const val MAX_PER_CHANNEL = 200
    }
}
