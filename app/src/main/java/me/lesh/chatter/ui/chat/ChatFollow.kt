package me.lesh.chatter.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
internal class NewSinceLeft {
    var count by mutableIntStateOf(0)
        private set

    /** The time of the newest message when the user left the bottom; null while they are there. */
    var since: Long? = null
        private set
    private var countedUntil = Long.MIN_VALUE

    /** The user is at the bottom. */
    fun startOver() {
        count = 0
        since = null
    }

    /** The user left the bottom earlier, when the newest message was from [since]. */
    fun goOnFrom(since: Long?) {
        this.since = since
    }

    /** Counts the new ones in [items]; the first list after leaving the bottom holds none. */
    fun countIn(items: List<ChatItem>) {
        val newest = items.lastOrNull()?.timestamp ?: Long.MIN_VALUE
        val from = since ?: newest.also {
            since = it
            countedUntil = it
        }
        // From the start as long as possible: after a while in the background the newest messages
        // come first and the ones before them a moment later.
        val reachesBack = items.isNotEmpty() && items.first().timestamp <= from
        count = if (reachesBack) items.newerThan(from) else count + items.newerThan(countedUntil)
        countedUntil = maxOf(countedUntil, newest)
    }

    private fun List<ChatItem>.newerThan(time: Long) = lastIndex - indexOfLast { it.timestamp <= time }
}
