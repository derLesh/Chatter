package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ReplyInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedInReplyTest {
    private val style = plainStyle.copy(nicknames = mapOf("blocked" to "A nickname"), blocked = setOf("blocked"))

    private fun replyTo(login: String, name: String = login) = ReplyInfo("1", login, name, "words", threadId = "1")

    @Test
    fun onlyAReplyToABlockedPersonIsCovered() {
        assertTrue(style.answersBlocked(replyTo("blocked", "ブロック")))
        assertTrue(style.answersBlocked(replyTo("Blocked")))
        assertFalse(style.answersBlocked(replyTo("someone", "blocked")))
    }

    @Test
    fun anUnblockedPersonShowsAgain() {
        assertFalse(style.copy(blocked = emptySet()).answersBlocked(replyTo("blocked")))
    }
}
