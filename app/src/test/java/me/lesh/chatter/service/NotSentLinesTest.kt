package me.lesh.chatter.service

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Test

class NotSentLinesTest {
    private fun line(id: String, kind: MessageKind = MessageKind.Chat, isMention: Boolean = false, isOwn: Boolean = false) =
        ChatItem(id = id, channel = "forsen", kind = kind, timestamp = 0, text = id, isMention = isMention, isOwn = isOwn)

    private val mention = line("mention", isMention = true)
    private val answer = line("answer", isOwn = true)
    private val notSent = line("not sent", MessageKind.Notice)

    @Test
    fun nothingIsKeptOfMentionsAndAnswersThatWentOut() =
        assertEquals(emptyList<ChatItem>(), notSentLines(listOf(mention, answer, mention)))

    @Test
    fun anAnswerThatWasNotSentIsKeptWithoutTheMentions() =
        assertEquals(listOf(answer, notSent), notSentLines(listOf(mention, answer, notSent, mention)))
}
