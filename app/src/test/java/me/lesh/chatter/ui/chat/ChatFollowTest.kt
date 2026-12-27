package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun onlyWhatCameSinceLeavingIsCountedAndOnlyOnce() {
        val new = NewSinceLeft(at(100, 200))
        assertEquals(0, new.count(at(100, 200)))
        assertEquals(2, new.count(at(100, 200, 300, 400)))
        assertEquals(0, new.count(at(100, 200, 300, 400)))
        assertEquals(1, new.count(at(100, 200, 300, 400, 500)))
    }

    @Test
    fun aFullChatThatDropsTheMessageLeftAtStillCountsRight() {
        val new = NewSinceLeft(at(100, 200))
        assertEquals(2, new.count(at(300, 400)))
        assertEquals(1, new.count(at(400, 500)))
    }

    @Test
    fun aClearedChatCountsNothing() {
        val new = NewSinceLeft(at(100))
        assertEquals(0, new.count(emptyList()))
        assertEquals(1, new.count(at(200)))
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
}
