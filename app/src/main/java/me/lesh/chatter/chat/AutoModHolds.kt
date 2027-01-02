package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.eventsub.HoldStatus

/**
 * Why AutoMod holds a message and how far the decision is. [messageId] is Twitch's id of the held
 * message, which the chat line does not carry as its own; [owner] is the account told of it, the one
 * whose decision counts.
 */
data class AutoModHold(
    val messageId: String,
    val reason: HoldReason,
    val owner: String,
    val state: State = State.Pending,
    /** The mod's display name, where Twitch named one. */
    val decidedBy: String? = null,
) {
    enum class State { Pending, Deciding, Allowed, Denied, Expired }

    val open: Boolean get() = state == State.Pending

    /** Nobody decided yet, as far as the chat knows; the user's own decision may be on its way. */
    val undecided: Boolean get() = state == State.Pending || state == State.Deciding
}

/** At most this many undecided messages stay on top of a full chat, which has at least 100 lines. */
internal const val MAX_HOLDS_KEPT = 50

/**
 * Which line of a full chat, oldest first, goes next: the oldest, but messages AutoMod holds stay
 * until they are decided, up to [MAX_HOLDS_KEPT] of them. In a chat that moved on they are all on top,
 * so this looks at no other lines, however long the chat is.
 */
internal inline fun <T> List<T>.nextToTrim(item: (T) -> ChatItem): Int {
    for (i in 0..minOf(MAX_HOLDS_KEPT, lastIndex)) if (!item(this[i]).awaitsDecision) return i
    return 0
}

/**
 * The messages AutoMod holds in each channel the user moderates, as lines in that chat with
 * buttons to let them in or deny them. Twitch announces each decision, whoever made it, and the
 * line then says who decided. Touched on the chat worker only.
 */
class AutoModHolds(
    private val buffers: MessageBuffers,
    private val builder: MessageBuilder,
    private val rooms: Rooms,
    /** The time on Twitch's clock, as the holds come with it. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** [heldAt] is by [now] where that is behind Twitch's time, or [expireLost] would come too early for it. */
    private class Undecided(val channel: String, val heldAt: Long)

    /** Held messages no one decided yet, by Twitch's id, oldest first. */
    private val undecided = LinkedHashMap<String, Undecided>()

    /** Held messages Twitch said were decided, so a late or repeated hold does not open them again. */
    private val decided = LinkedHashSet<String>()

    fun onHeld(event: EventSubEvent.AutoModHeld, owner: String) {
        val channel = rooms.channelOf(event.channelId) ?: return
        // Also drops what the previous account's session still delivered after a switch.
        if (channel !in rooms.moderated.value) return
        if (event.messageId in decided || event.messageId in undecided || event.heldAt <= now() - LIFETIME_MS) return
        val item = builder.buildFetched(
            channel = channel,
            channelId = event.channelId,
            id = lineId(event.messageId),
            login = event.login,
            displayName = event.displayName,
            userId = event.userId.ifEmpty { null },
            text = event.text,
            emotesTag = emotesTag(event.fragments),
            timestamp = event.heldAt,
        )
        undecided[event.messageId] = Undecided(channel, minOf(event.heldAt, now()))
        buffers.add(item.copy(autoMod = AutoModHold(event.messageId, event.reason, owner)))
    }

    fun onResolved(event: EventSubEvent.AutoModResolved) {
        markDecided(event.messageId)
        val channel = undecided.remove(event.messageId)?.channel ?: rooms.channelOf(event.channelId) ?: return
        val state = when (event.status) {
            HoldStatus.Approved -> AutoModHold.State.Allowed
            HoldStatus.Denied -> AutoModHold.State.Denied
            HoldStatus.Expired, HoldStatus.Invalid -> AutoModHold.State.Expired
        }
        setState(channel, event.messageId, state, event.moderator)
    }

    /**
     * Takes the line's buttons away while the user's decision is on its way. Null when it was no
     * longer open, e.g. a second tap, or another mod was quicker.
     */
    fun decide(item: ChatItem): AutoModHold? {
        val hold = item.autoMod ?: return null
        if (hold.messageId !in undecided) return null
        var taken: AutoModHold? = null
        buffers.update(item.channel, item.id) { line ->
            val current = line.autoMod?.takeIf { it.open } ?: return@update line
            taken = current
            line.copy(autoMod = current.copy(state = AutoModHold.State.Deciding))
        }
        return taken
    }

    /** Twitch took the user's decision; its own word on it may come later or not at all. */
    fun decided(hold: AutoModHold, channel: String, allowed: Boolean, by: String) {
        if (undecided.remove(hold.messageId) == null) return
        markDecided(hold.messageId)
        setState(channel, hold.messageId, if (allowed) AutoModHold.State.Allowed else AutoModHold.State.Denied, by)
    }

    /** Twitch refused the user's decision for good, e.g. because the hold expired unannounced. */
    fun close(hold: AutoModHold, channel: String) {
        if (undecided.remove(hold.messageId) == null) return
        setState(channel, hold.messageId, AutoModHold.State.Expired, by = null)
    }

    /** Twitch did not take the user's decision this time: the buttons come back, unless it was decided meanwhile. */
    fun reopen(hold: AutoModHold, channel: String) {
        if (hold.messageId !in undecided) return
        buffers.update(channel, lineId(hold.messageId)) { line ->
            val current = line.autoMod?.takeIf { it.state == AutoModHold.State.Deciding } ?: return@update line
            line.copy(autoMod = current.copy(state = AutoModHold.State.Pending))
        }
    }

    /** Closes what nobody decided on for [LIFETIME_MS]. */
    fun expireLost() {
        val oldest = now() - LIFETIME_MS
        val lost = undecided.entries.filter { it.value.heldAt <= oldest }
        lost.forEach { (messageId, hold) ->
            undecided.remove(messageId)
            setState(hold.channel, messageId, AutoModHold.State.Expired, by = null)
        }
    }

    /** A mod no more: the held messages there are not the user's to decide or read, and their lines go. */
    fun keepOnly(channels: Set<String>) {
        undecided.values.removeAll { it.channel !in channels }
        buffers.changeAll { if (it.autoMod != null && it.channel !in channels) null else it }
    }

    fun forget(channel: String) {
        undecided.entries.removeAll { it.value.channel == channel }
    }

    fun clear() {
        undecided.clear()
        decided.clear()
    }

    private fun setState(channel: String, messageId: String, state: AutoModHold.State, by: String?) {
        buffers.update(channel, lineId(messageId)) { line ->
            val hold = line.autoMod ?: return@update line
            line.copy(autoMod = hold.copy(state = state, decidedBy = by ?: hold.decidedBy))
        }
    }

    private fun markDecided(messageId: String) {
        decided += messageId
        if (decided.size > MAX_DECIDED) decided.remove(decided.first())
    }

    companion object {
        /**
         * Twitch lets a held message expire, but says neither when it did nor after how long. This
         * is Chatter's own limit; until then an expired one still has its buttons, and Twitch
         * refuses to let it in.
         */
        const val LIFETIME_MS = 10 * 60_000L

        private const val MAX_DECIDED = 200

        /**
         * The line's own id: Twitch may send the allowed message under the held one's id, and both
         * are in the chat then.
         */
        fun lineId(messageId: String) = "automod-$messageId"
    }
}
