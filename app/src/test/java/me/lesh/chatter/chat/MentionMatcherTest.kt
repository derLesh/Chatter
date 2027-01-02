package me.lesh.chatter.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionMatcherTest {
    private val haru = MentionMatcher("haru", listOf("speedrun"), shownName = "하루")

    @Test
    fun aNameInAnotherScriptCountsBehindAnAtSign() {
        for (text in listOf("@하루 hi", "hi @하루", "(@하루)", "@하루, hi", "@하루\uDB40\uDC00", "@haru", "haru hi", "speedrun")) assertTrue(text, haru.matches(text))
    }

    /** "하루" is Korean for a day. */
    @Test
    fun theSameWordInASentenceIsNoMention() {
        for (text in listOf("하루 종일", "좋은 하루", "@하루종일", "@다니엘 하루", "me@하루", "@ 하루")) assertFalse(text, haru.matches(text))
    }

    @Test
    fun aGuestIsMentionedByNobody() {
        assertFalse(MentionMatcher("", emptyList(), shownName = "").matches("@ @하루"))
    }
}
