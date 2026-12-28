package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.mutableStateOf
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import org.junit.Assert.assertEquals
import org.junit.Test

class InboxPlaceTest {
    private val place = InboxPlace(
        pager = PagerState(currentPage = INBOX_TAB_WHISPERS) { 3 },
        mentions = LazyListState(4, 10),
        whispers = LazyListState(7, 20),
        foundWhispers = LazyListState(2),
        saved = LazyListState(9),
        keptForReturn = mutableStateOf(false),
    )

    @Test
    fun `back from a message, every list is where it was`() {
        place.keepForReturn()
        place.onOpen()
        assertEquals(INBOX_TAB_WHISPERS, place.pager.currentPage)
        assertEquals(listOf(4 to 10, 7 to 20, 2 to 0, 9 to 0), scrolled())
    }

    @Test
    fun `closed and opened again, it starts at the top`() {
        place.onOpen()
        assertAtTop()
    }

    @Test
    fun `a place is kept for one return only`() {
        place.keepForReturn()
        place.onOpen()
        place.onOpen()
        assertAtTop()
    }

    @Test
    fun `opened by a notification, it starts at the top and forgets the kept place`() {
        place.keepForReturn()
        place.onOpenFromOutside()
        assertAtTop()
        place.mentions.requestScrollToItem(3)
        place.onOpen()
        assertAtTop()
    }

    private fun scrolled() = listOf(place.mentions, place.whispers, place.foundWhispers, place.saved)
        .map { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }

    private fun assertAtTop() {
        assertEquals(INBOX_TAB_MENTIONS, place.pager.currentPage)
        assertEquals(List(4) { 0 to 0 }, scrolled())
    }
}
