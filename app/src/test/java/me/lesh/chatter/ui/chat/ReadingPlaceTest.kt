package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.eventsub.HoldReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which place a chat opens at again, and where that place is in the messages by then. */
class ReadingPlaceTest {
    private val place = ReadingPlace(key = "200", timestamp = 200, offset = 12, newestWhenLeft = 300)
    private val kept = ReadingPlaces().apply { limitTo(listOf("forsen", "xqc")) }

    @Test
    fun theMessageIsFoundHoweverManyCameSince() {
        assertEquals(1, place.rowIn(at(100, 200, 300)))
        assertEquals(400, place.rowIn(at(*LongArray(402) { 100L + it * 100 })))
    }

    @Test
    fun aMessageTwitchConfirmedMeanwhileIsStillTheSame() {
        val confirmed = at(100, 200, 300).map { if (it.id == "200") it.copy(id = "from Twitch", sentAs = "200") else it }
        assertEquals(1, place.rowIn(confirmed))
    }

    @Test
    fun theNextNewerMessageStandsInForADeletedOne() {
        assertEquals(1, place.rowIn(at(100, 300, 400)))
    }

    @Test
    fun aPlaceTheChatNoLongerReachesBackToIsGone() {
        assertNull("trimmed", place.rowIn(at(300, 400)))
        assertNull("cleared", place.rowIn(emptyList()))
        assertNull("nothing newer left", place.rowIn(at(50, 100)))
    }

    @Test
    fun everyPageKeepsItsOwnPlace() {
        val other = place.copy(key = "300", timestamp = 300)
        kept.keep("forsen", place)
        kept.keep("xqc", other)
        assertEquals(place, kept.of("forsen"))
        assertEquals(other, kept.of("xqc"))
    }

    @Test
    fun aChatLeftAtItsNewestMessageOpensThere() {
        kept.keep("forsen", place)
        kept.keep("forsen", null)
        assertNull(kept.of("forsen"))
    }

    @Test
    fun aRemovedPageTakesItsPlaceAlong() {
        kept.keep("forsen", place)
        kept.keep("xqc", place)
        kept.limitTo(listOf("xqc"))
        // It was on screen, which it leaves only now.
        kept.keep("forsen", place)
        assertNull(kept.of("forsen"))
        assertEquals(place, kept.of("xqc"))
    }

    @Test
    fun nothingIsLeftAfterALogout() {
        kept.keep("forsen", place)
        kept.limitTo(emptyList())
        kept.limitTo(listOf("forsen", "xqc"))
        assertNull(kept.of("forsen"))
    }

    private fun at(vararg timestamps: Long) =
        timestamps.map { ChatItem(id = "$it", channel = "forsen", kind = MessageKind.Chat, timestamp = it) }

    @Test
    fun whoeverReadsAHeldMessageStaysThereWhileTheChatRunsThroughBelow() {
        val held = at(50).map { it.copy(autoMod = AutoModHold("50", HoldReason.Other, owner = "me")) }
        val list = held + at(300, 400, 500)
        assertEquals("right below it", 2, place.copy(showsHeld = true).rowIn(list))
        assertNull("read somewhere else", place.rowIn(list))
        assertNull("decided and gone", place.copy(showsHeld = true).rowIn(at(300, 400, 500)))
    }
}
