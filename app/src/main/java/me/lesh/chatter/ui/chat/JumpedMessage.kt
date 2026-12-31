package me.lesh.chatter.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import me.lesh.chatter.chat.ChatItem

/**
 * A message among the newest has too little below it to get to the middle, where a jump puts any other.
 * New messages carry it up there, then the chat stands still.
 */
@Composable
internal fun CarryJumpedMessage(
    items: List<ChatItem>,
    chat: HeldChat,
    listState: LazyListState,
    follow: ChatFollow,
    newSinceLeft: NewSinceLeft,
    glide: ChatGlide?,
    coveredAbove: () -> Int,
) {
    val pace = remember { ArrivalPace() }
    val currentItems by rememberUpdatedState(items)
    fun countBelowTheScreen() {
        val lowest = currentItems.lastOrNull { it.listKey == listState.bottomKey } ?: return
        newSinceLeft.sawUpTo(lowest.timestamp, currentItems)
    }
    // Before the new rows are laid out, so that no frame shows the message anywhere else.
    DisposableEffect(items) {
        val carried = follow.carried
        val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == carried }
        if (carried != null && row != null && !chat.isHeld && !listState.isScrollInProgress) {
            val index = items.lastIndex - items.indexOfLast { it.listKey == carried }
            val middle = listState.layoutInfo.roomAround(row, coveredAbove = coveredAbove() + (glide?.extraHeight ?: 0)) / 2
            if (index > items.lastIndex || listState.canScrollBackward || row.offset >= middle) {
                countBelowTheScreen()
                follow.leave()
            } else {
                if (pace.isCalmAfter(follow.arrivedIn(items), SystemClock.uptimeMillis())) glide?.startFrom(follow.newestShown)
                // As far as that: with too little below it yet, the list stays at its bottom.
                listState.requestScrollToItem(index, -middle)
                follow.carry(carried, newest = items.last().listKey)
                chat.settled(items)
            }
        }
        onDispose {}
    }
    LaunchedEffect(follow.carried == null) {
        if (follow.carried != null) snapshotFlow { listState.bottomKey }.collect { countBelowTheScreen() }
    }
    // The chat was left on the way, and the messages since then may have carried it all the way.
    LaunchedEffect(Unit) {
        if (follow.carried == null) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        val rows = currentItems
        val at = rows.indexOfLast { it.listKey == follow.carried }
        if (at < 0) return@LaunchedEffect
        listState.scrollToRow(rows.lastIndex - at, below = 0.5f, coveredAbove = coveredAbove())
        follow.carry(rows[at].listKey, newest = rows.last().listKey)
    }
}
