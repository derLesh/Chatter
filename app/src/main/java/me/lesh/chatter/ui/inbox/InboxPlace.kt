package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import me.lesh.chatter.util.INBOX_TAB_MENTIONS

/** Held outside the inbox, which leaves composition for a message it opens. */
@Stable
internal class InboxPlace(
    val pager: PagerState,
    val mentions: LazyListState,
    val whispers: LazyListState,
    val foundWhispers: LazyListState,
    val saved: LazyListState,
    keptForReturn: MutableState<Boolean>,
) {
    private var keptForReturn by keptForReturn

    /** Call when the inbox closes for something opened in it. */
    fun keepForReturn() {
        keptForReturn = true
    }

    /** Call when the user opens the inbox: it starts at the top, unless it was left through [keepForReturn]. */
    fun onOpen() {
        if (!keptForReturn) startAtTop()
        keptForReturn = false
    }

    /** Call when a notification or the shortcut opens the inbox. */
    fun onOpenFromOutside() {
        keptForReturn = false
        startAtTop()
    }

    private fun startAtTop() {
        pager.requestScrollToPage(INBOX_TAB_MENTIONS)
        listOf(mentions, whispers, foundWhispers, saved).forEach { it.requestScrollToItem(0) }
    }
}

@Composable
internal fun rememberInboxPlace(): InboxPlace {
    val pager = rememberPagerState { 3 }
    val mentions = rememberLazyListState()
    val whispers = rememberLazyListState()
    val foundWhispers = rememberLazyListState()
    val saved = rememberLazyListState()
    val keptForReturn = rememberSaveable { mutableStateOf(false) }
    return remember { InboxPlace(pager, mentions, whispers, foundWhispers, saved, keptForReturn) }
}
