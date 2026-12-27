package me.lesh.chatter.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.lesh.chatter.chat.ChatItem

/**
 * Whether a chat follows new messages. Decided anew whenever the user's scrolling ends, however they
 * scrolled: with a finger, a mouse wheel, a trackpad, the keyboard or TalkBack.
 *
 * [held]: a finger is on the chat, which follows no message until it lifts.
 */
internal class ChatFollow(private val held: () -> Boolean = { false }) {
    var leftNewest by mutableStateOf(false)
        private set

    val following get() = !leftNewest && !held()

    /** The key of the message the list was last put at while following. */
    var newestShown: String? = null
        private set

    /** The list was put at its newest message, [key], and stays with the newest from now on. */
    fun followFrom(key: String?) {
        leftNewest = false
        newestShown = key
    }

    /** How many of [items] are newer than the message the list was last put at. */
    fun arrivedIn(items: List<ChatItem>): Int = items.lastIndex - items.indexOfLast { it.listKey == newestShown }

    /** The user goes to an older message. */
    fun leave() {
        leftNewest = true
    }

    /**
     * Scrolling ended with the row at [index] at the bottom, [offset] pixels of it out of sight.
     * Partway into a tall newest message is not the bottom yet. New messages wait for the scrolling
     * to end and push the one the user stayed at up a row meanwhile, which is not leaving the bottom:
     * a wheel turned at the end of a busy chat would stop it otherwise.
     */
    fun settledAt(index: Int, offset: Int, key: Any?) {
        leftNewest = offset != 0 || (index != 0 && (leftNewest || key == null || key != newestShown))
        if (!leftNewest && key is String) newestShown = key
    }
}

/**
 * Counts what came since the user left the bottom, by time: in a busy chat the message they left at
 * is trimmed while they read.
 */
internal class NewSinceLeft(items: List<ChatItem>) {
    private var countedUntil = items.lastOrNull()?.timestamp ?: Long.MIN_VALUE

    /** How many of [items] are newer than what was counted before. */
    fun count(items: List<ChatItem>): Int {
        val new = items.lastIndex - items.indexOfLast { it.timestamp <= countedUntil }
        countedUntil = maxOf(countedUntil, items.lastOrNull()?.timestamp ?: countedUntil)
        return new
    }
}

/**
 * Whether messages come slowly enough for the chat to glide. In a faster one nobody can follow it,
 * and it would never come to rest.
 */
internal class ArrivalPace {
    /** When each message of the last second came, up to one more than is calm. */
    private val lastSecond = ArrayDeque<Long>()

    /** Whether the chat is still calm once [arrived] more messages came at [now], in milliseconds. */
    fun isCalmAfter(arrived: Int, now: Long): Boolean {
        while (lastSecond.isNotEmpty() && now - lastSecond.first() >= 1_000) lastSecond.removeFirst()
        repeat(arrived.coerceAtMost(CALM_PER_SECOND + 1)) { lastSecond.addLast(now) }
        return lastSecond.size <= CALM_PER_SECOND
    }

    private companion object {
        const val CALM_PER_SECOND = 10
    }
}
