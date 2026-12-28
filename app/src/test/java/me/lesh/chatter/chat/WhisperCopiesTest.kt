package me.lesh.chatter.chat

import me.lesh.chatter.chat.WhisperCopies.Route.EventSub
import me.lesh.chatter.chat.WhisperCopies.Route.Irc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperCopiesTest {
    private var clock = 1_000_000L
    private val copies = WhisperCopies { clock }

    private fun arrives(route: WhisperCopies.Route, text: String, login: String = "someone", owner: String = "1") =
        copies.earlierCopy(route, owner, login, text, id = "$route $text") == null

    @Test
    fun theSecondCopyIsDroppedWhicheverWayCameFirst() {
        assertTrue(arrives(Irc, "hi"))
        assertFalse(arrives(EventSub, "hi"))
        assertTrue(arrives(EventSub, "again"))
        assertFalse(arrives(Irc, "again"))
    }

    @Test
    fun theSameTextSentTwiceArrivesTwice() {
        val kept = listOf(Irc, EventSub, Irc, EventSub, EventSub, Irc).map { arrives(it, "?") }
        assertEquals(listOf(true, false, true, false, true, false), kept)
    }

    @Test
    fun aWhisperOnOneWayOnlyIsAlwaysKept() {
        repeat(3) { assertTrue(arrives(Irc, "?")) }
    }

    @Test
    fun anotherSenderOrAccountIsAnotherWhisper() {
        assertTrue(arrives(Irc, "hi"))
        assertTrue(arrives(EventSub, "hi", login = "other"))
        assertTrue(arrives(EventSub, "hi", owner = "2"))
        assertFalse("names are compared without case", arrives(EventSub, "hi", login = "SomeOne"))
    }

    @Test
    fun aCopyLaterThanAMinuteIsKept() {
        assertTrue(arrives(Irc, "hi"))
        clock += 61_000
        assertTrue(arrives(EventSub, "hi"))
    }
}
