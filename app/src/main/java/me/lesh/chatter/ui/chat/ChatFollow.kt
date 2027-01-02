package me.lesh.chatter.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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

    /** The key of the message the user jumped to, while new ones carry it up to the middle. */
    var carried: String? by mutableStateOf(null)
        private set

    /** The list came to its newest message, [key], and stays with the newest from now on. */
    fun followFrom(key: String?) {
        leftNewest = false
        carried = null
        newestShown = key
    }

    /** How many of [items] are newer than the message the list was last put at. */
    fun arrivedIn(items: List<ChatItem>): Int = items.lastIndex - items.indexOfLast { it.listKey == newestShown }

    /** The user goes to a message, and the chat stays there until they scroll. */
    fun leave() {
        leftNewest = true
        carried = null
    }

    /** Like [leave], but the message [key] still goes up with the new ones. The list is at its [newest] message. */
    fun carry(key: String, newest: String?) {
        leftNewest = true
        carried = key
        newestShown = newest
    }

    /**
     * Nothing scrolls, and the row at [index] is at the bottom, [offset] pixels of it out of sight.
     * Partway into a tall newest message is not the bottom yet. New messages wait for the scrolling
     * to end and push the one the user stayed at up a row meanwhile, which is not leaving the bottom:
     * a wheel turned at the end of a busy chat would stop it otherwise.
     */
    fun settledAt(index: Int, offset: Int, key: Any?) {
        leftNewest = offset != 0 || (index != 0 && (leftNewest || key == null || key != newestShown))
        carried = null
        if (!leftNewest && key is String) newestShown = key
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

    /** The chat stands still at the bottom of [items]. */
    fun startOverAt(items: List<ChatItem>) {
        startOver()
        countIn(items)
    }

    /** The user saw [items] up to the time [seen]. */
    fun sawUpTo(seen: Long, items: List<ChatItem>) {
        since = maxOf(seen, since ?: seen)
        countIn(items)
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
        // A message AutoMod holds stays on top after the ones below it are gone.
        val oldest = items.firstOrNull { !it.awaitsDecision }
        val reachesBack = oldest != null && oldest.timestamp <= from
        count = if (reachesBack) items.newerThan(from) else count + items.newerThan(countedUntil)
        countedUntil = maxOf(countedUntil, newest)
    }

    private fun List<ChatItem>.newerThan(time: Long) = lastIndex - indexOfLast { it.timestamp <= time }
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
