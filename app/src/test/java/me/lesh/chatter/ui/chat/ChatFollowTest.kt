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
    fun theMessageLeftAtIsNotTheBottomOnTheWayBack() {
        follow.leave()
        follow.settledAt(index = 2, offset = 0, key = "newest")
        assertFalse(follow.following)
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
}
