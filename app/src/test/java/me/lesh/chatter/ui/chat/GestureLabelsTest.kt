package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.TapAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TalkBack says what a tap does for this very message, not what the settings say in general. */
class GestureLabelsTest {
    private val message = ChatItem(
        id = "1",
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = 0,
        login = "bob",
        displayName = "Bob",
        text = "hi",
    )
    private val notice = message.copy(kind = MessageKind.Notice, login = null, displayName = null)

    private fun chat(tap: TapAction) = GestureLabels(
        tap,
        hold = TapAction.UserCard,
        reply = "Reply",
        mention = "Mention",
        userCard = "Card",
        conversation = "Conversation",
    )

    private fun GestureLabels.tap(item: ChatItem, deleted: DeletedMessages = DeletedMessages.StruckThrough) = tapOn(item, deleted)

    @Test
    fun aTapIsNamedAfterTheSetting() {
        assertEquals("Reply", chat(TapAction.Reply).tap(message))
        assertEquals("Mention", chat(TapAction.Mention).tap(message))
        assertEquals("Card", chat(TapAction.UserCard).tap(message))
        assertNull(chat(TapAction.Nothing).tap(message))
    }

    @Test
    fun aMessageThatCannotBeAnsweredOpensTheCard() {
        assertEquals("Card", chat(TapAction.Reply).tap(notice))
        assertEquals("Card", chat(TapAction.Mention).tap(notice))
        assertEquals("Card", chat(TapAction.Reply).tap(message.copy(id = MessageBuilder.OWN_ID_PREFIX + "1")))
        val deleted = message.copy(deleted = true)
        assertEquals("Reply", chat(TapAction.Reply).tap(deleted))
        assertEquals("Card", chat(TapAction.Reply).tap(deleted, DeletedMessages.TextReplaced))
    }

    @Test
    fun aBubbleHasNoCardToOpen() {
        val bubble = GestureLabels(tap = TapAction.Reply, hold = TapAction.Reply, reply = "Reply")
        assertEquals("Reply", bubble.holdOn(message, DeletedMessages.StruckThrough))
        assertEquals("Reply", bubble.tapOnReplyLine(message, DeletedMessages.StruckThrough))
        assertNull(bubble.tap(notice))
    }

    @Test
    fun aTapDoesNotAnswerWhereASwipeDoes() {
        val swiping = Settings(swipeToReply = true)
        assertEquals(TapAction.Nothing, swiping.tapOnMessage(guest = false))
        assertEquals(TapAction.Reply, Settings().tapOnMessage(guest = false))
        assertEquals(TapAction.Reply, swiping.tapOnMessage(guest = true))
        assertEquals(TapAction.Reply, swiping.copy(readOnly = true).tapOnMessage(guest = false))
        assertEquals(TapAction.Mention, swiping.copy(messageTap = TapAction.Mention).tapOnMessage(guest = false))
    }

    @Test
    fun aBubbleIsAnsweredByHoldingOrSwipingWhereASwipeAnswers() {
        assertEquals(
            setOf(MessageGesture.Hold, MessageGesture.Swipe),
            MessageGesture.entries.filter { it.answers(swiping = true) }.toSet(),
        )
        assertEquals(
            MessageGesture.entries - MessageGesture.Allow - MessageGesture.Deny,
            MessageGesture.entries.filter { it.answers(swiping = false) },
        )
    }
}
