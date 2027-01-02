package me.lesh.chatter.chat

/** What keeps the user from writing freely, so the input can say so before Twitch does. */
enum class ChatRestriction { SubsOnly, FollowersOnly, EmoteOnly }

/** Twitch keeping the user out of a channel's chat, as the input shows it. */
sealed interface Penalty {
    /** From [from] to [until], in epoch milliseconds; the timeout ends on its own then. */
    data class TimedOut(val from: Long, val until: Long) : Penalty {
        /** Whole seconds left at [now], rounded up. */
        fun secondsLeft(now: Long): Long = when {
            // The phone's clock was set back. Twitch refuses a message that is still too early.
            now < from -> 0
            else -> ((until - now + 999) / 1000).coerceAtLeast(0)
        }

        companion object {
            fun startingAt(now: Long, seconds: Long) = TimedOut(from = now, until = now + seconds * 1000)
        }
    }

    /** Until a moderator lifts it, which Twitch does not announce; a message that gets through ends it. */
    data object Banned : Penalty
}

/** Slow mode holding the user back after a message, from [from] to [until], in epoch milliseconds. */
data class SlowWait(val from: Long, val until: Long) {
    /** How much of the wait is still ahead at [now], from 1 when it starts to 0 when it ends. */
    fun shareLeft(now: Long): Float =
        if (until <= from) 0f else ((until - now).toFloat() / (until - from)).coerceIn(0f, 1f)

    /** Whole seconds left at [now], rounded up, so the last second shows as 1 rather than 0. */
    fun secondsLeft(now: Long): Int = when {
        // The phone's clock was set back. Twitch refuses a message that is still too early.
        now < from -> 0
        else -> ((until - now + 999) / 1000).toInt().coerceAtLeast(0)
    }
}

/**
 * Twitch's message limits, checked before sending. Twitch enforces them itself; this only spares
 * the user writing a message to find out.
 */
object SendLimits {
    /** Twitch's maximum message length, in characters as a person counts them. */
    const val MAX_LENGTH = 500

    /**
     * The longest whisper Twitch delivers whole to someone who has whispered the user before. To
     * anyone else it cuts a whisper at [MAX_LENGTH], without saying so.
     */
    const val WHISPER_MAX_LENGTH = 10_000

    /**
     * The longest whisper to send to someone. Chatter only knows the whispers that came while it was
     * connected, so without one from [them] it takes the shorter limit, which holds either way.
     */
    fun whisperMaxLength(them: List<InboxWhisper>): Int =
        if (them.any { !it.outgoing }) WHISPER_MAX_LENGTH else MAX_LENGTH

    /** From here on the input shows the remaining characters: the last fifth before [maxLength]. */
    fun counterFrom(maxLength: Int): Int = maxLength - maxLength / 5

    /** Characters as Twitch counts them: an emoji of two UTF-16 units is one. */
    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** [text] cut to [MAX_LENGTH] as Twitch counts, never through the middle of an emoji. */
    fun cut(text: String): String =
        if (length(text) <= MAX_LENGTH) text else text.substring(0, text.offsetByCodePoints(0, MAX_LENGTH))

    /**
     * Moderators, VIPs and the broadcaster bypass slow, followers-only and subscriber-only mode.
     */
    private fun exempt(role: ChatRole?) = role != null && role != ChatRole.Viewer

    /** Seconds the user has to wait after a message here; 0 if none. */
    fun slowSeconds(state: RoomState?, role: ChatRole?): Int =
        if (state == null || exempt(role)) 0 else state.slow

    /**
     * The mode that may keep the user from writing here, or null. Following cannot be seen from the
     * chat, so followers-only is shown to everyone it may affect.
     */
    fun restriction(state: RoomState?, role: ChatRole?, subscribed: Boolean): ChatRestriction? = when {
        state == null -> null
        state.subsOnly && !subscribed && !exempt(role) -> ChatRestriction.SubsOnly
        // Subscribers practically always follow too.
        state.followersOnly >= 0 && !subscribed && !exempt(role) -> ChatRestriction.FollowersOnly
        // Only those who can delete messages bypass emote-only.
        state.emoteOnly && role != ChatRole.Moderator && role != ChatRole.Broadcaster -> ChatRestriction.EmoteOnly
        else -> null
    }
}
