package me.lesh.chatter.ui.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState

/**
 * Shows the row at [index] of a list that starts at the bottom, with the share [below] of the free
 * room under it: 0.5 puts it in the middle, 1 at the top.
 */
internal suspend fun LazyListState.scrollToRow(index: Int, below: Float) {
    scrollToItem(index)
    val row = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val room = (layoutInfo.viewportEndOffset - row.size).coerceAtLeast(0)
    // From where it is now: with little above it, the row did not get all the way down.
    scrollBy(row.offset - room * below)
}
