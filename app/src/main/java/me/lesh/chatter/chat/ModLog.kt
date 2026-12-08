package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.ModAction
import java.util.UUID
import kotlin.math.abs

/** How the chat words what a mod did, in the user's language. */
fun interface ModLogNotices {
    /** Null for an action the chat does not mention. */
    fun describe(moderator: String, action: ModAction): String?
}

/**
 * The chat's lines about moderation where the user is a mod. IRC says that someone was timed out,
 * banned or the chat cleared; EventSub says the same with the mod's name and reason, and also what
 * IRC never says, like unbans and mode changes. Which arrives first varies, so the later one of a
 * pair improves or skips the line the earlier one wrote. A deleted message gets no line: IRC's
 * CLEARMSG and EventSub both mark the message itself, by its id, and EventSub adds who deleted it.
 * Touched on the chat worker only.
 */
class ModLog(
    private val buffers: MessageBuffers,
    private val notices: ModLogNotices,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Line(val key: String, val id: String, val at: Long, val named: Boolean, val seconds: Int?)

    /**
     * Lines still waiting for the other source, oldest first. Each pairs once, so a second timeout of
     * the same user right after the first gets a line of its own.
     */
    private val unpaired = ArrayList<Line>()

    /** When the chat last said something about an action, by [key], for [saidSince]. */
    private val said = LinkedHashMap<String, Long>()

    private class Deleter(val moderator: String, val at: Long)

    /**
     * Mods who deleted a message EventSub reported before the message itself was in the chat, by
     * message id. IRC can lag behind, or hold a channel's messages until its emotes are there.
     */
    private val deleters = LinkedHashMap<String, Deleter>()

    /** IRC's line about [target] (null: the whole chat), timed out for [seconds] if set, banned if not. */
    fun fromIrc(channel: String, target: String?, seconds: Int?, text: String) {
        val key = key(channel, target, timeout = seconds != null)
        markSaid(key)
        // EventSub already said it, with the mod's name.
        partner(key, named = true, seconds)?.let {
            unpaired.remove(it)
            return
        }
        unpaired += Line(key, add(channel, text), now(), named = false, seconds = seconds)
    }

    /** IRC's CLEARMSG: the message [messageId] was deleted. */
    fun deletedFromIrc(channel: String, messageId: String) {
        val deleter = deleters.remove(messageId)?.takeIf { it.at >= now() - PAIR_WINDOW_MS }
        buffers.markDeleted(channel, deleter?.moderator) { it.id == messageId }
    }

    fun fromEventSub(channel: String, moderator: String, action: ModAction) {
        val target = when (action) {
            is ModAction.Ban -> action.target.login
            is ModAction.Timeout -> action.target.login
            ModAction.Clear -> null
            is ModAction.Delete -> {
                deleted(channel, moderator, action.messageId)
                return
            }
            else -> {
                liftedLogin(action)?.let { markSaid(liftKey(channel, it)) }
                if (action is ModAction.Warn) markSaid(warnKey(channel, action.target.login))
                notices.describe(moderator, action)?.let { add(channel, it) }
                return
            }
        }
        val seconds = (action as? ModAction.Timeout)?.seconds
        val key = key(channel, target, timeout = seconds != null)
        markSaid(key)
        val earlier = partner(key, named = false, seconds)
        // IRC's duration is exact; EventSub's is worked out from when the timeout ends.
        val exact = if (action is ModAction.Timeout && earlier?.seconds != null) action.copy(seconds = earlier.seconds) else action
        val text = notices.describe(moderator, exact) ?: return
        if (earlier != null) {
            buffers.update(channel, earlier.id) { it.copy(systemText = text, text = text) }
            unpaired.remove(earlier)
        } else {
            unpaired += Line(key, add(channel, text), now(), named = true, seconds = seconds)
        }
    }

    /**
     * Whether IRC or EventSub reported a timeout (or a ban, if not [timeout]) of [target] since [since],
     * epoch millis; null [target] is a clear. Lets the user's own command skip its confirmation.
     */
    fun saidSince(channel: String, target: String?, timeout: Boolean, since: Long): Boolean =
        (said[key(channel, target, timeout)] ?: Long.MIN_VALUE) >= since

    /** Whether EventSub reported a ban or timeout of [target] lifted since [since], epoch millis. IRC never does. */
    fun liftedSince(channel: String, target: String, since: Long): Boolean =
        (said[liftKey(channel, target)] ?: Long.MIN_VALUE) >= since

    /** Whether EventSub reported a warning of [target] since [since], epoch millis. IRC never does. */
    fun warnedSince(channel: String, target: String, since: Long): Boolean =
        (said[warnKey(channel, target)] ?: Long.MIN_VALUE) >= since

    fun clear() {
        unpaired.clear()
        said.clear()
        deleters.clear()
    }

    /** Marks the message, whether or not IRC's CLEARMSG did already, or remembers the mod until it arrives. */
    private fun deleted(channel: String, moderator: String, messageId: String) {
        if (buffers.update(channel, messageId) { it.copy(deleted = true, deletedBy = moderator) }) return
        deleters[messageId] = Deleter(moderator, now())
        if (deleters.size > MAX_REMEMBERED) deleters.remove(deleters.keys.first())
    }

    private fun markSaid(key: String) {
        said.remove(key)
        said[key] = now()
        if (said.size > MAX_REMEMBERED) said.remove(said.keys.first())
    }

    /**
     * The waiting line from the other source this one pairs with: for timeouts the one closest in
     * length, as two of the same user can be waiting at once, otherwise the oldest. A timeout of
     * another length is another mod's, whose own line from the other source is still to come.
     */
    private fun partner(key: String, named: Boolean, seconds: Int?): Line? {
        val oldest = now() - PAIR_WINDOW_MS
        unpaired.removeAll { it.at < oldest }
        while (unpaired.size > MAX_REMEMBERED) unpaired.removeAt(0)
        val candidates = unpaired.filter { it.key == key && it.named == named }
        if (seconds == null) return candidates.firstOrNull()
        return candidates
            .filter { abs((it.seconds ?: seconds) - seconds) <= DURATION_SLACK_S }
            .minByOrNull { abs((it.seconds ?: seconds) - seconds) }
    }

    /** A timeout and a ban of the same user right after another are two actions, not one pair. */
    private fun key(channel: String, target: String?, timeout: Boolean) =
        channel + '\u0000' + target?.lowercase().orEmpty() + if (timeout) "\u0000t" else ""

    private fun liftedLogin(action: ModAction): String? = when (action) {
        is ModAction.Unban -> action.target.login
        is ModAction.Untimeout -> action.target.login
        else -> null
    }

    private fun liftKey(channel: String, target: String) = key(channel, target, timeout = false) + "\u0000u"

    private fun warnKey(channel: String, target: String) = key(channel, target, timeout = false) + "\u0000w"

    private fun add(channel: String, text: String): String {
        val id = UUID.randomUUID().toString()
        buffers.add(
            ChatItem(
                id = id, channel = channel, kind = MessageKind.Notice,
                timestamp = now(), systemText = text, text = text,
            )
        )
        return id
    }

    private companion object {
        /** IRC and EventSub report the same action within about a second; this leaves room for a slow network. */
        const val PAIR_WINDOW_MS = 30_000L
        const val MAX_REMEMBERED = 64

        /** EventSub's duration is worked out from two timestamps and can be a second or two off IRC's. */
        const val DURATION_SLACK_S = 5
    }
}
