package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.eventsub.HoldReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a chat follows new messages, and what it counts while it does not. */
class ChatFollowTest {
    private val follow = ChatFollow().apply { followFrom("newest") }

    @Test
    fun scrollingUpStopsFollowingUntilTheBottomIsReachedAgain() {
        follow.settledAt(index = 3, offset = 10, key = "older")
        assertFalse(follow.following)
        follow.settledAt(index = 1, offset = 0, key = "almost newest")
        assertFalse(follow.following)
        follow.settledAt(index = 0, offset = 0, key = "newest")
        assertTrue(follow.following)
    }

    @Test
    fun partwayIntoATallNewestMessageIsNotTheBottom() {
        follow.settledAt(index = 0, offset = 40, key = "newest")
        assertFalse(follow.following)
    }

    @Test
    fun aScrollAtTheBottomKeepsFollowingWhileMessagesArrive() {
        follow.settledAt(index = 2, offset = 0, key = "newest")
        assertTrue(follow.following)
    }

    @Test
    fun aSecondFlingAtTheBottomKeepsFollowing() {
        follow.leave()
        follow.settledAt(index = 0, offset = 0, key = "newest by now")
        follow.settledAt(index = 3, offset = 0, key = "newest by now")
        assertTrue(follow.following)
    }

    @Test
    fun aFingerOnTheChatStopsFollowingWithoutLeavingTheBottom() {
        var held = true
        val follow = ChatFollow(held = { held })
        assertFalse(follow.following)
        assertFalse(follow.leftNewest)
        held = false
        assertTrue(follow.following)
    }

    @Test
    fun theMessageLeftAtIsNotTheBottomOnTheWayBack() {
        follow.leave()
        follow.settledAt(index = 2, offset = 0, key = "newest")
        assertFalse(follow.following)
    }

    @Test
    fun touchingTheBottomIsEnoughToFollowAgain() {
        follow.leave()
        follow.followFrom("newest by now")
        follow.settledAt(index = 4, offset = 0, key = "newest by now")
        assertTrue(follow.following)
    }

    @Test
    fun turningBackUpAfterTouchingTheBottomLeavesItAgain() {
        for ((index, offset, key) in listOf(Triple(1, 0, "older"), Triple(0, 1, "newest by now"), Triple(5, 1, "newest by now"))) {
            follow.leave()
            follow.followFrom("newest by now")
            follow.settledAt(index, offset, key)
            assertFalse(follow.following)
        }
    }

    @Test
    fun anEmptyChatIsFollowed() {
        val empty = ChatFollow().apply { followFrom(null) }
        empty.settledAt(index = 0, offset = 0, key = null)
        assertTrue(empty.following)
        empty.settledAt(index = 1, offset = 0, key = null)
        assertFalse(empty.following)
    }

    private fun at(vararg timestamps: Long) =
        timestamps.map { ChatItem(id = "$it", channel = "forsen", kind = MessageKind.Chat, timestamp = it) }

    /** The count on the button after each of [lists]. */
    private fun NewSinceLeft.counts(vararg lists: List<ChatItem>) = lists.map {
        countIn(it)
        count
    }

    @Test
    fun onlyWhatCameSinceLeavingIsCountedAndOnlyOnce() {
        val new = NewSinceLeft()
        assertEquals(
            listOf(0, 0, 2, 2, 3),
            new.counts(at(100, 200), at(100, 200), at(100, 200, 300, 400), at(100, 200, 300, 400), at(100, 200, 300, 400, 500)),
        )
    }

    @Test
    fun aFullChatThatDropsTheMessageLeftAtStillCountsRight() {
        assertEquals(listOf(0, 2, 3), NewSinceLeft().counts(at(100, 200), at(300, 400), at(400, 500)))
    }

    @Test
    fun aClearedChatCountsNothing() {
        assertEquals(listOf(0, 0, 1), NewSinceLeft().counts(at(100), emptyList(), at(200)))
    }

    @Test
    fun aChatEmptyWhenLeftCountsAllThatComes() {
        assertEquals(listOf(0, 2, 3), NewSinceLeft().counts(emptyList(), at(100, 200), at(100, 200, 300)))
    }

    @Test
    fun messagesFilledInBelowNewerOnesAreCountedToo() {
        assertEquals(listOf(0, 2, 4), NewSinceLeft().counts(at(100), at(100, 400, 500), at(100, 200, 300, 400, 500)))
    }

    @Test
    fun theCountGoesOnWhenTheChatIsBack() {
        val before = NewSinceLeft()
        before.counts(at(100), at(100, 200))
        val after = NewSinceLeft().apply { goOnFrom(before.since) }
        assertEquals(listOf(1, 3), after.counts(at(100, 200), at(100, 200, 300, 400)))
    }

    @Test
    fun theCountStartsOverAtTheBottom() {
        val new = NewSinceLeft()
        new.counts(at(100), at(100, 200))
        new.startOver()
        assertEquals(0, new.count)
        assertEquals(listOf(0, 1), new.counts(at(100, 200), at(100, 200, 300)))
    }

    @Test
    fun aChatStandingStillAtTheBottomCountsOnlyWhatComesAfterThat() {
        val new = NewSinceLeft()
        new.counts(at(100), at(100, 200))
        new.startOverAt(at(100, 200))
        assertEquals(listOf(0, 1), new.counts(at(100, 200), at(100, 200, 300)))
    }

    @Test
    fun aMessageIsCarriedUntilTheUserScrollsOrGoesElsewhere() {
        val ends = mapOf<String, ChatFollow.() -> Unit>(
            "scrolled up" to { settledAt(index = 0, offset = 5, key = "newest") },
            "scrolled to the bottom" to { settledAt(index = 0, offset = 0, key = "newest") },
            "to the newest" to { followFrom("newest") },
            "another jump" to { leave() },
        )
        for ((how, end) in ends) {
            follow.carry("mention", newest = "newest")
            assertFalse(how, follow.following)
            assertEquals(how, "mention", follow.carried)
            follow.end()
            assertNull(how, follow.carried)
        }
    }

    @Test
    fun whatWasSeenOnTheWayUpIsNotNew() {
        val new = NewSinceLeft()
        new.startOverAt(at(100, 200))
        val now = at(100, 200, 300, 400, 500)
        new.countIn(now)
        new.sawUpTo(300, now)
        assertEquals(2, new.count)
        new.sawUpTo(200, now)
        assertEquals("scrolled up again", 2, new.count)
    }

    @Test
    fun onlyMessagesBelowTheOneShownHaveArrived() {
        follow.followFrom("200")
        assertEquals(0, follow.arrivedIn(at(100, 200)))
        assertEquals(2, follow.arrivedIn(at(100, 200, 300, 400)))
        assertEquals("filled in above", 0, follow.arrivedIn(at(100, 150, 200)))
        assertEquals("the one shown is gone", 2, follow.arrivedIn(at(300, 400)))
    }

    @Test
    fun aFewMessagesASecondAreCalm() {
        val pace = ArrivalPace()
        for (now in 0L..3_000L step 200) assertTrue("at $now", pace.isCalmAfter(arrived = 1, now = now))
        assertTrue("several at once", pace.isCalmAfter(arrived = 3, now = 3_300))
    }

    @Test
    fun aRushIsNotCalmUntilItIsOver() {
        val pace = ArrivalPace()
        assertFalse(pace.isCalmAfter(arrived = 500, now = 0))
        assertFalse(pace.isCalmAfter(arrived = 1, now = 900))
        assertTrue(pace.isCalmAfter(arrived = 1, now = 1_000))
        val calm = (0L..2_000L step 100).map { pace.isCalmAfter(arrived = 5, now = 10_000 + it) }
        assertFalse("50 a second", calm.drop(3).any { it })
    }

    /** A message AutoMod holds stays on top of a busy chat after the ones the count started from are gone. */
    @Test
    fun theCountGoesOnBelowAHeldMessage() {
        val held = at(50).map { it.copy(autoMod = AutoModHold("50", HoldReason.Other, owner = "me")) }
        val counts = NewSinceLeft().counts(held + at(100, 200), held + at(200, 300), held + at(400, 500), held + at(500, 600))
        assertEquals(listOf(0, 1, 3, 4), counts)
    }
}
