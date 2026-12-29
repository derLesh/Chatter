package me.lesh.chatter.ui

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatSheetStateTest {
    private val message = ChatItem("m1", "forsen", MessageKind.Chat, timestamp = 0, login = "viewer")
    private val sheets = ChatSheetState().apply { useAccount("me") }

    @Test
    fun aCardClosesOnceAnotherAccountIsActive() {
        sheets.actionItem = message
        sheets.useAccount("me")
        assertEquals("the same account logged in again", message, sheets.actionItem)

        sheets.useAccount("other")
        assertNull(sheets.actionItem)
    }

    @Test
    fun whatBelongsToNoAccountStaysOpen() {
        sheets.noteTarget = "viewer"
        sheets.threadOf = message
        sheets.useAccount("other")
        assertEquals("viewer", sheets.noteTarget)
        assertEquals(message, sheets.threadOf)
    }
}
