package me.lesh.chatter.ui.chat

import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.DeletedMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a screen reader says of messages that are only struck through or grayed out. */
class SpokenStateTest {
    private val message = ChatItem(
        id = "1",
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = 0,
        login = "bob",
        displayName = "Bob",
        text = "hi",
        body = MessageBody.of(listOf(Segment.Text("hi"))),
    )
    private val deleted = message.copy(deleted = true)
    private val shownAsWritten = DeletedMessages.entries - DeletedMessages.TextReplaced

    @Test
    fun aDeletedMessageIsCalledDeleted() {
        shownAsWritten.forEach { assertEquals(it.name, R.string.message_deleted, it.spokenState(deleted)) }
    }

    @Test
    fun aMessageTwitchRefusedIsCalledNotSent() {
        DeletedMessages.entries.forEach { assertEquals(it.name, R.string.whisper_not_sent, it.spokenState(deleted.copy(id = "local-1"))) }
    }

    @Test
    fun whatTheLineSaysIsNotRepeated() {
        assertNull(DeletedMessages.TextReplaced.spokenState(deleted))
        DeletedMessages.entries.forEach { assertNull(it.name, it.spokenState(deleted.copy(deletedBy = "Mod"))) }
    }

    @Test
    fun theOthersHaveNoState() {
        DeletedMessages.entries.forEach { assertNull(it.name, it.spokenState(message)) }
        assertNull(DeletedMessages.StruckThrough.spokenState(message.copy(id = "local-1")))
    }
}
