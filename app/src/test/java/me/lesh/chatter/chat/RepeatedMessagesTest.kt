package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatedMessagesTest {
    @Test
    fun theFirstSpaceIsDoubled() {
        assertEquals("gg  wp chat", RepeatedMessages.vary("gg wp chat"))
    }

    @Test
    fun aSingleWordGetsTheInvisibleEnding() {
        assertEquals("Pog ͏", RepeatedMessages.vary("Pog"))
    }

    @Test
    fun theSpaceAfterACommandIsLeftAlone() {
        // Twitch takes "/me " as the command, so doubling that space would change nothing.
        assertEquals("/me waves  hello", RepeatedMessages.vary("/me waves hello"))
        assertEquals("/me waves ͏", RepeatedMessages.vary("/me waves"))
        assertEquals(". .a  b", RepeatedMessages.vary(". .a b"))
        assertEquals(".hi ͏", RepeatedMessages.vary(".hi"))
    }

    @Test
    fun onlyTheSameLineWithinThirtySecondsIsARepeat() {
        assertTrue(RepeatedMessages.isRepeat("Pog", "Pog", sinceMs = 1_000))
        assertFalse(RepeatedMessages.isRepeat("Pog", "Pog", sinceMs = 30_000))
        assertFalse(RepeatedMessages.isRepeat("Pog", "KEKW", sinceMs = 1_000))
        assertFalse(RepeatedMessages.isRepeat("Pog", null, sinceMs = 1_000))
    }
}
