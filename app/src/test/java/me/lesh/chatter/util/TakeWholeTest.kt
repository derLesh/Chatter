package me.lesh.chatter.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TakeWholeTest {
    private val smile = "\uD83D\uDE00"

    @Test
    fun anEmojiOnTheLimitGoesWhole() {
        assertEquals("ab", "ab$smile".takeWhole(3))
        assertEquals("ab$smile", "ab$smile".takeWhole(4))
        assertEquals("", smile.takeWhole(1))
    }

    @Test
    fun otherTextIsCutAtTheLimit() {
        assertEquals("abc", "abcd".takeWhole(3))
        assertEquals("abc", "abc".takeWhole(10))
        assertEquals("", "abc".takeWhole(0))
    }
}
