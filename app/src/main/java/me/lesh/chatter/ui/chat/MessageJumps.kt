package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The first of [lists] that holds the message [id], or null once it is clear that it is gone.
 *
 * A list without it proves nothing at first: in the background a chat's list stops updating, so
 * right after a tap on a notification it still is the one from before that message. Right after a
 * start the message may come with the history, for as long as [historyLoading].
 */
internal suspend fun awaitListWith(
    id: String,
    lists: Flow<List<ChatItem>>,
    historyLoading: Flow<Boolean>,
): List<ChatItem>? {
    withTimeoutOrNull(HISTORY_WAIT_MS) {
        combine(lists, historyLoading) { list, loading -> list.has(id) || (list.isNotEmpty() && !loading) }.first { it }
    }
    return withTimeoutOrNull(CATCH_UP_WAIT_MS) { lists.first { it.has(id) } }
}

private fun List<ChatItem>.has(id: String) = any { it.id == id }

private const val HISTORY_WAIT_MS = 10_000L

/** Far longer than a chat takes to update its list; a slow phone is still drawing its first frames then. */
private const val CATCH_UP_WAIT_MS = 2_000L
