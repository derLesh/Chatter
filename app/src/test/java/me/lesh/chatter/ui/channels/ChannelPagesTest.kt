package me.lesh.chatter.ui.channels

import me.lesh.chatter.ui.channels.ChannelPages.Companion.ORIGIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelPagesTest {
    private val plain = ChannelPages(channels = 4, carousel = false)
    private val carousel = ChannelPages(channels = 4, carousel = true)

    @Test
    fun withoutTheCarouselAPageIsAChannel() {
        assertEquals(4, plain.count)
        assertEquals(0, plain.channelAt(0))
        assertEquals(3, plain.channelAt(3))
        assertEquals(2, plain.pageOf(2))
    }

    @Test
    fun withoutTheCarouselThereIsNothingPastTheEnds() {
        assertNull(plain.channelAt(4))
        assertNull(plain.channelAt(-1))
    }

    @Test
    fun theCarouselStartsInTheMiddleWithRoomToWrapBothWays() {
        assertEquals(ORIGIN * 2, carousel.count)
        assertEquals(0, carousel.channelAt(ORIGIN))
        assertEquals(ORIGIN, carousel.pageOf(0))
    }

    @Test
    fun pastTheLastChannelComesTheFirst() {
        assertEquals(3, carousel.channelAt(ORIGIN + 3))
        assertEquals(0, carousel.channelAt(ORIGIN + 4))
        assertEquals(1, carousel.channelAt(ORIGIN + 5))
    }

    @Test
    fun beforeTheFirstChannelComesTheLast() {
        assertEquals(3, carousel.channelAt(ORIGIN - 1))
        assertEquals(2, carousel.channelAt(ORIGIN - 2))
    }

    @Test
    fun pickingAChannelTakesTheShortWayRound() {
        // From channel 0, the last of four is one swipe back, not three forward.
        assertEquals(ORIGIN - 1, carousel.pageOf(3, from = ORIGIN))
        assertEquals(ORIGIN + 1, carousel.pageOf(1, from = ORIGIN))
        // And from wherever the user is, not from the origin.
        assertEquals(ORIGIN + 7, carousel.pageOf(3, from = ORIGIN + 6))
    }

    @Test
    fun pickingTheChannelAlreadyOnScreenStaysPut() {
        assertEquals(ORIGIN + 6, carousel.pageOf(2, from = ORIGIN + 6))
    }

    @Test
    fun aChannelThatIsNotThereLeavesThePagerWhereItIs() {
        assertEquals(ORIGIN + 6, carousel.pageOf(9, from = ORIGIN + 6))
        assertEquals(ORIGIN + 6, carousel.pageOf(-1, from = ORIGIN + 6))
    }

    @Test
    fun oneChannelHasNothingToWrapAroundTo() {
        val single = ChannelPages(channels = 1, carousel = true)
        assertFalse(single.wrapping)
        assertEquals(1, single.count)
        assertEquals(0, single.channelAt(0))
        assertNull(single.channelAt(1))
    }

    @Test
    fun withTwoChannelsEitherDirectionIsTheSameOneStepAway() {
        val two = ChannelPages(channels = 2, carousel = true)
        assertTrue(two.wrapping)
        assertEquals(1, two.channelAt(ORIGIN + 1))
        assertEquals(1, two.channelAt(ORIGIN - 1))
        assertEquals(ORIGIN + 1, two.pageOf(1, from = ORIGIN))
    }

    @Test
    fun noChannelsShowNothingAnywhere() {
        val none = ChannelPages(channels = 0, carousel = true)
        assertEquals(0, none.count)
        assertNull(none.channelAt(0))
    }

    private val four = listOf("a", "b", "c", "d")

    @Test
    fun removingTheChannelOnScreenShowsTheOneTakingItsPlace() {
        // "b" on screen, a few laps past the origin.
        val page = ORIGIN + 9
        val after = carousel.follow(four, listOf("a", "c", "d"), page)
        assertEquals(1, after.channelAt(page))
        // Swiping on still runs through the list in order.
        assertEquals(2, after.channelAt(page + 1))
        assertEquals(0, after.channelAt(page - 1))
    }

    @Test
    fun removingTheLastChannelOnScreenShowsTheNewLastOne() {
        val page = ORIGIN + 7
        val after = carousel.follow(four, listOf("a", "b", "c"), page)
        assertEquals(2, after.channelAt(page))
    }

    @Test
    fun removingAnotherChannelKeepsTheOneOnScreen() {
        val page = ORIGIN + 7
        val after = carousel.follow(four, listOf("b", "c", "d"), page)
        assertEquals(2, after.channelAt(page))
    }

    @Test
    fun addingAChannelKeepsTheOneOnScreen() {
        val page = ORIGIN + 6
        val after = carousel.follow(four, four + "e", page)
        assertEquals(2, after.channelAt(page))
    }

    @Test
    fun withoutTheCarouselNothingIsMoved() {
        val after = plain.follow(four, listOf("a", "b", "c"), 3)
        assertEquals(ORIGIN, after.origin)
        assertEquals(2, after.pageOf(2))
    }

    @Test
    fun theFirstChannelsKeepTheOrigin() {
        val after = ChannelPages(channels = 0, carousel = true).follow(emptyList(), four, 0)
        assertEquals(ORIGIN, after.origin)
    }

    @Test
    fun aMovedChannelIsFollowedToItsNewPage() {
        val sorted = listOf("d", "a", "b", "c")
        assertEquals(3, plain.follow(four, sorted, 2).pageAfter(plain, four, sorted, 2))
        assertEquals("a removed one leaves its page to the next", 2, plain.pageAfter(plain, four, listOf("a", "b", "d"), 2))

        val page = ORIGIN + 6
        val after = carousel.follow(four, sorted, page)
        assertEquals(page, after.pageAfter(carousel, four, sorted, page))
        assertEquals(3, after.channelAt(page))
    }

    /** The pages and the pager's page after the list went from [before] to [keys] with [page] on screen. */
    private fun ChannelPages.changed(before: List<String>, keys: List<String>, page: Int, carousel: Boolean = this.carousel): Pair<ChannelPages, Int> {
        val after = follow(before, keys, page, carousel)
        return after to after.pageAfter(this, before, keys, page)
    }

    /** From [page], both neighbours show a channel and every pick lands on the channel picked. */
    private fun assertWrapsAround(pages: ChannelPages, page: Int) {
        assertTrue(pages.wrapping)
        assertEquals("room to the left", true, page - 1000 >= 0)
        assertEquals("room to the right", true, page + 1000 < pages.count)
        val here = pages.channelAt(page)!!
        assertEquals((here + 1).mod(pages.channels), pages.channelAt(page + 1))
        assertEquals((here - 1).mod(pages.channels), pages.channelAt(page - 1))
        repeat(pages.channels) { assertEquals(it, pages.channelAt(pages.pageOf(it, from = page))) }
    }

    @Test
    fun aSecondChannelTurnsASingleOneIntoACarousel() {
        val single = ChannelPages(channels = 1, carousel = true)
        val (pages, page) = single.changed(listOf("a"), listOf("a", "b"), 0)
        assertEquals("the one on screen stays", 0, pages.channelAt(page))
        assertWrapsAround(pages, page)
        assertEquals(page + 1, pages.pageOf(1, from = page))
    }

    @Test
    fun aSecondChannelInFrontKeepsTheOneOnScreen() {
        val single = ChannelPages(channels = 1, carousel = true)
        val (pages, page) = single.changed(listOf("a"), listOf("b", "a"), 0)
        assertEquals(1, pages.channelAt(page))
        assertWrapsAround(pages, page)
    }

    @Test
    fun severalChannelsAtOnceTurnASingleOneIntoACarousel() {
        val single = ChannelPages(channels = 1, carousel = true)
        val keys = listOf("b", "a", "c")
        val (pages, page) = single.changed(listOf("a"), keys, 0)
        assertEquals(1, pages.channelAt(page))
        assertWrapsAround(pages, page)
    }

    @Test
    fun theFirstChannelsStartInTheMiddle() {
        val none = ChannelPages(channels = 0, carousel = true)
        val (pages, page) = none.changed(emptyList(), four, 0)
        assertEquals(0, pages.channelAt(page))
        assertWrapsAround(pages, page)
    }

    @Test
    fun removingTheSecondLastChannelEndsTheCarousel() {
        val two = ChannelPages(channels = 2, carousel = true)
        for ((shown, left) in listOf("a" to "a", "b" to "b", "a" to "b", "b" to "a")) {
            val page = ORIGIN + 6 + listOf("a", "b").indexOf(shown)
            val (pages, after) = two.changed(listOf("a", "b"), listOf(left), page)
            assertFalse(pages.wrapping)
            assertEquals("$shown on screen, $left left", 0, after)
            assertEquals(0, pages.channelAt(after))
            assertEquals(0, pages.pageOf(0, from = after))
        }
    }

    @Test
    fun removingTheLastOneAndAddingTwoWrapsAgain() {
        val (single, page) = ChannelPages(channels = 2, carousel = true).changed(listOf("a", "b"), listOf("b"), ORIGIN + 1)
        val (pages, after) = single.changed(listOf("b"), listOf("a", "b", "c"), page)
        assertEquals(1, pages.channelAt(after))
        assertWrapsAround(pages, after)
    }

    @Test
    fun turningTheCarouselOnOrOffKeepsTheChannelOnScreen() {
        val (on, onPage) = plain.changed(four, four, 2, carousel = true)
        assertEquals(2, on.channelAt(onPage))
        assertWrapsAround(on, onPage)
        val (off, offPage) = on.changed(four, four, onPage + 5, carousel = false)
        assertEquals("five swipes on from the third is the fourth", 3, offPage)
        assertEquals(3, off.channelAt(offPage))
    }

    @Test
    fun losingEveryChannelGoesBackToTheStart() {
        val (pages, page) = carousel.changed(four, emptyList(), ORIGIN + 9)
        assertEquals(0, page)
        assertNull(pages.channelAt(page))
    }
}
