package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.HoldReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** A message AutoMod holds back until a mod decides. [item] is built for drawing; [owner] is the account told of it. */
data class HeldMessage(val item: ChatItem, val reason: HoldReason, val heldAt: Long, val owner: String)

/**
 * The messages AutoMod holds in each channel the user moderates, oldest first. Twitch announces
 * each decision, whoever made it, so the queue empties itself. Touched on the chat worker only.
 */
class AutoModQueue(
    private val builder: MessageBuilder,
    private val rooms: Rooms,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _held = MutableStateFlow<Map<String, List<HeldMessage>>>(emptyMap())
    /** Per channel. */
    val held: StateFlow<Map<String, List<HeldMessage>>> = _held

    /** Held messages Twitch said were decided, so a failed request of the user's does not bring one back. */
    private val decided = LinkedHashSet<String>()

    fun onHeld(event: EventSubEvent.AutoModHeld, owner: String) {
        val channel = rooms.channelOf(event.channelId) ?: return
        // Also drops what the previous account's session still delivered after a switch.
        if (channel !in rooms.moderated.value) return
        val item = builder.buildFetched(
            channel = channel,
            channelId = event.channelId,
            id = event.messageId,
            login = event.login,
            displayName = event.displayName,
            userId = event.userId.ifEmpty { null },
            text = event.text,
            emotesTag = emotesTag(event.fragments),
            timestamp = event.heldAt,
        ).also { it.body.prepare() }
        add(channel, HeldMessage(item, event.reason, event.heldAt, owner))
    }

    fun onResolved(event: EventSubEvent.AutoModResolved) {
        val channel = rooms.channelOf(event.channelId) ?: return
        markDecided(event.messageId)
        remove(channel, event.messageId)
    }

    /** Back into the queue after Twitch did not take the user's decision, unless it was decided meanwhile. */
    fun putBack(held: HeldMessage) {
        if (held.item.channel in rooms.moderated.value) add(held.item.channel, held)
    }

    /** Twitch says when a hold expires; this drops those whose end was lost with the connection. */
    fun dropExpired() = _held.update { all ->
        val oldest = now() - LIFETIME_MS
        if (all.values.all { list -> list.all { it.heldAt > oldest } }) return@update all
        all.mapValues { (_, list) -> list.filter { it.heldAt > oldest } }.filterValues { it.isNotEmpty() }
    }

    private fun add(channel: String, held: HeldMessage) {
        val oldest = now() - LIFETIME_MS
        if (held.item.id in decided || held.heldAt <= oldest) return
        _held.update { all ->
            val list = all[channel].orEmpty()
            if (list.any { it.item.id == held.item.id }) return@update all
            all + (channel to (list.filter { it.heldAt > oldest } + held).sortedBy { it.heldAt }.takeLast(MAX_PER_CHANNEL))
        }
    }

    private fun markDecided(messageId: String) {
        decided += messageId
        if (decided.size > MAX_DECIDED) decided.remove(decided.first())
    }

    /** Takes a message out once the user decided, before Twitch confirms it. */
    /** False when it was no longer offered, e.g. a second tap while the card slides away. */
    fun decide(held: HeldMessage): Boolean {
        val offered = _held.value[held.item.channel].orEmpty().any { it.item.id == held.item.id }
        remove(held.item.channel, held.item.id)
        return offered
    }

    private fun remove(channel: String, messageId: String) = _held.update { all ->
        val list = all[channel] ?: return@update all
        val rest = list.filterNot { it.item.id == messageId }
        when {
            rest.size == list.size -> all
            rest.isEmpty() -> all - channel
            else -> all + (channel to rest)
        }
    }

    fun forget(channel: String) = _held.update { it - channel }

    fun keepOnly(channels: Set<String>) = _held.update { all -> if (all.keys.all { it in channels }) all else all.filterKeys { it in channels } }

    fun clear() {
        _held.value = emptyMap()
        decided.clear()
    }

    companion object {
        /**
         * Twitch lets a held message expire after a few minutes and says so; one whose end was lost
         * with the connection is dropped after this.
         */
        const val LIFETIME_MS = 10 * 60_000L

        private const val MAX_DECIDED = 200

        /** Enough to work through; a raid of spam should not fill the memory. */
        private const val MAX_PER_CHANNEL = 50
    }
}
