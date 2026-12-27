package me.lesh.chatter.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import me.lesh.chatter.chat.ChatItem
import kotlin.math.abs

/**
 * Where a chat is read further up: the message at the bottom of the screen, by its [key] and
 * [timestamp], with [offset] pixels of it out of sight. [newestWhenLeft] is the time of the newest
 * message when the user left the bottom, which the button counts from.
 */
data class ReadingPlace(val key: String, val timestamp: Long, val offset: Int, val newestWhenLeft: Long?) {
    /**
     * The row of this place in a list of [items], newest first. If its message was deleted, the next
     * newer one stands in; null once the chat no longer reaches back that far.
     */
    fun rowIn(items: List<ChatItem>): Int? {
        val at = items.indexOfLast { it.listKey == key }
        if (at >= 0) return items.lastIndex - at
        val next = items.indexOfFirst { it.timestamp >= timestamp }
        return if (next > 0) items.lastIndex - next else null
    }
}

/**
 * Where each page of a window is read further up while it is off screen: behind another tab, behind
 * another screen, or while the phone turns. In memory only. A page left at its newest message has
 * no place here and opens at the newest again.
 */
class ReadingPlaces {
    private var pages: Set<String> = emptySet()
    private val places = HashMap<String, ReadingPlace>()

    fun of(page: String): ReadingPlace? = places[page]

    /** [page] left the screen, read further up at [place] or, with null, at its newest message. */
    fun keep(page: String, place: ReadingPlace?) {
        // A removed page leaves the screen after it left the list.
        if (place != null && page in pages) places[page] = place else places.remove(page)
    }

    /** Forgets every page but [pages], also those still to come. */
    fun limitTo(pages: Collection<String>) {
        this.pages = pages.toSet()
        places.keys.retainAll(this.pages)
    }
}

/**
 * Holds the place in [listState] while the user reads further up. Opens the list at [start] instead
 * of at its newest message, and passes the place to [onLeave] when the list leaves the screen, or
 * null if it was at its newest message.
 */
@Composable
internal fun HoldReadingPlace(
    items: List<ChatItem>,
    listState: LazyListState,
    follow: ChatFollow,
    newSinceLeft: NewSinceLeft,
    start: ReadingPlace?,
    onLeave: (ReadingPlace?) -> Unit,
) {
    val held = remember { HeldPlace(start) }
    val currentItems by rememberUpdatedState(items)
    val currentOnLeave by rememberUpdatedState(onLeave)
    // A jump to a message can lay out new rows before they are composed; then only the new list has
    // the row on screen, and falling back to the place from before would undo the jump.
    fun placeNow(rows: List<ChatItem>): ReadingPlace? {
        if (follow.following) return null
        val since = newSinceLeft.since
        return listState.placeIn(rows, since) ?: listState.placeIn(currentItems, since) ?: held.place
    }
    DisposableEffect(Unit) {
        onDispose { currentOnLeave(placeNow(currentItems)) }
    }
    // An effect runs before the new rows are laid out, so the old place is never drawn.
    DisposableEffect(items) {
        held.place?.let { place ->
            val row = place.rowIn(items)
            if (row == null) {
                listState.requestScrollToItem(0)
                follow.followFrom(items.lastOrNull()?.listKey)
            } else if (follow.following) {
                // The chat just opened.
                follow.leave()
                newSinceLeft.goOnFrom(place.newestWhenLeft)
                listState.requestScrollToItem(row, place.offset)
            } else if (abs(row - listState.firstVisibleItemIndex) > FOUND_BY_COMPOSE) {
                listState.requestScrollToItem(row, place.offset)
            }
        }
        onDispose { held.place = placeNow(items) }
    }
}

private class HeldPlace(var place: ReadingPlace?)

private fun LazyListState.placeIn(items: List<ChatItem>, newestWhenLeft: Long?): ReadingPlace? {
    val key = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key
    val item = items.lastOrNull { it.listKey == key } ?: return null
    return ReadingPlace(item.listKey, item.timestamp, firstVisibleItemScrollOffset, newestWhenLeft)
}

/**
 * How many rows a message can move and Compose still finds it on its own, which it does within about
 * 100. After a while in the background, hundreds of messages come at once.
 */
private const val FOUND_BY_COMPOSE = 50
