package me.lesh.chatter.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.filterNotNull

/**
 * Keeps a reversed list at its newest message by the rules of the chat ([ChatFollow]), for the
 * short lists without its glide and its button: whoever reads further up stays there, except when
 * they send something themselves. [messages] are the rows of [list], the newest first.
 */
@Composable
internal fun <T> FollowNewest(list: LazyListState, messages: List<T>, key: (T) -> String, isOwn: (T) -> Boolean) {
    val follow = remember { ChatFollow() }
    val newest by rememberUpdatedState(messages.firstOrNull()?.let(key))
    val known = remember { messages.mapTo(HashSet(), key) }
    val nudge = with(LocalDensity.current) { NUDGE.roundToPx() }
    fun toNewest() {
        list.requestScrollToItem(0)
        follow.followFrom(newest)
    }
    fun followsFromHere(): Boolean {
        val offset = list.firstVisibleItemScrollOffset.takeIf { it > nudge } ?: 0
        follow.settledAt(list.firstVisibleItemIndex, offset, list.bottomKey)
        return follow.following
    }
    // Before the new rows are laid out: the list would hold on to the row at the bottom and put
    // them below it, out of sight.
    DisposableEffect(messages) {
        if (messages.startsWithNewOwn(known, key, isOwn) || (!list.isScrollInProgress && followsFromHere())) toNewest()
        messages.mapTo(known, key)
        onDispose {}
    }
    LaunchedEffect(list) {
        snapshotFlow { if (list.isScrollInProgress && !list.canScrollBackward) list.bottomKey else null }
            .filterNotNull()
            .collect(follow::followFrom)
    }
    LaunchedEffect(list) {
        // What came during the user's scrolling did not take the list along.
        snapshotFlow { list.isScrollInProgress }.dropWhile { !it }.filterNot { it }.collect {
            if (followsFromHere() && list.bottomKey != newest) toNewest()
        }
    }
}

/**
 * Scrolled up by less than a line, the list still follows: no button here leads back to what would
 * otherwise come out of sight.
 */
private val NUDGE = 16.dp

/**
 * Whether the user wrote one of the messages in front of those with a key in [known]. An own one
 * further back is not new: a late history brings it, or it is the newest again after a deletion.
 */
internal fun <T> List<T>.startsWithNewOwn(known: Set<String>, key: (T) -> String, isOwn: (T) -> Boolean): Boolean =
    takeWhile { key(it) !in known }.any(isOwn)
