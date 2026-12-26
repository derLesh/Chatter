package me.lesh.chatter.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.lesh.chatter.chat.ChatItem

/**
 * Whether a chat follows new messages. Decided anew whenever the user's scrolling ends, however they
 * scrolled: with a finger, a mouse wheel, a trackpad, the keyboard or TalkBack.
 */
internal class ChatFollow {
    var following by mutableStateOf(true)
        private set

    /** The key of the message the list was last put at while following. */
    private var newestShown: String? = null

    /** The list was put at its newest message, [key], and stays with the newest from now on. */
    fun followFrom(key: String?) {
        following = true
        newestShown = key
    }

    /** How many of [items] are newer than the message the list was last put at. */
    fun arrivedIn(items: List<ChatItem>): Int = items.lastIndex - items.indexOfLast { it.listKey == newestShown }

    /** The user goes to an older message. */
    fun leave() {
        following = false
    }

    /**
     * Scrolling ended with the row at [index] at the bottom, [offset] pixels of it out of sight.
     * Partway into a tall newest message is not the bottom yet. New messages wait for the scrolling
     * to end and push the one the user stayed at up a row meanwhile, which is not leaving the bottom:
     * a wheel turned at the end of a busy chat would stop it otherwise.
     */
    fun settledAt(index: Int, offset: Int, key: Any?) {
        following = offset == 0 && (index == 0 || (following && key != null && key == newestShown))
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
 * Whether messages come slowly enough for their rows to move into place. In a faster chat the rows
 * would still be on their way when the next ones come, and be drawn over them.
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
