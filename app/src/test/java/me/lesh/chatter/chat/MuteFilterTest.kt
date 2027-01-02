package me.lesh.chatter.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MuteFilterTest {
    private fun hides(word: String, author: String = "someone", text: String = "hello", displayName: String = author) =
        MuteFilter(listOf(word)).mutes(author, displayName, text)

    @Test
    fun aNameWithAnAtSignHidesWhatThatPersonWrites() {
        for (word in listOf("nightbot", "@nightbot", " @Nightbot ")) assertTrue(word, hides(word, author = "nightbot"))
        assertTrue(hides("@하루", author = "haru", displayName = "하루"))
        assertFalse(hides("@night", author = "nightbot"))
    }

    @Test
    fun aNameWithAnAtSignHidesOnlyThatInATextOfOthers() {
        assertTrue(hides("@nightbot", text = "ask @Nightbot, please"))
        assertFalse(hides("@nightbot", text = "nightbot is a bot"))
        assertTrue(hides("nightbot", text = "nightbot is a bot"))
    }

    @Test
    fun anAtSignAloneHidesNobody() {
        assertFalse(hides("@"))
        assertTrue(hides("@", text = "you @ me"))
        assertFalse(MuteFilter(listOf("@", "spoiler")).mutes("someone", "Someone", "hello"))
    }
}
