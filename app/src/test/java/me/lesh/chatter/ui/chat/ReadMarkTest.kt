package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.eventsub.HoldReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the unread line goes, whatever happened to the list meanwhile. */
class ReadMarkTest {
    private fun at(id: String, timestamp: Long) =
        ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = timestamp)

    private val list = listOf(at("a", 100), at("b", 200), at("c", 300), at("d", 400))

    @Test
    fun whatCameAfterTheLastMessageSeenIsNew() {
        assertEquals(Unseen(first = 2, count = 2, cutOff = false), ReadMark("b", 200).unseenIn(list))
    }

    @Test
    fun nothingIsNewWhenTheLastMessageSeenIsStillTheNewest() {
        assertNull(ReadMark("d", 400).unseenIn(list))
        assertNull(ReadMark("d", 400).unseenIn(emptyList()))
    }

    @Test
    fun aHiddenLastMessageIsFoundAgainByItsTime() {
        // "b" was deleted by a moderator and is hidden.
        assertEquals(Unseen(first = 1, count = 3, cutOff = false), ReadMark("gone", 150).unseenIn(list))
    }

    @Test
    fun moreThanTheListHoldsStartsAtTheTopAndSaysSo() {
        assertEquals(Unseen(first = 0, count = 4, cutOff = true), ReadMark("trimmed", 50).unseenIn(list))
    }

    @Test
    fun chattersLinesAloneAreNothingNew() {
        val withLines = list + ChatItem(id = "line", channel = "forsen", kind = MessageKind.Notice, timestamp = 500) +
            at("own", 600).copy(isOwn = true)
        assertNull(ReadMark("d", 400).unseenIn(withLines))
    }

    @Test
    fun theLineGoesAboveTheFirstMessageSomeoneElseWrote() {
        val withLine = listOf(at("a", 100), ChatItem(id = "line", channel = "forsen", kind = MessageKind.Notice, timestamp = 150), at("b", 200))
        assertEquals(Unseen(first = 2, count = 1, cutOff = false), ReadMark("a", 100).unseenIn(withLine))
    }

    /** It stays on top of a busy chat, above what is gone already. */
    @Test
    fun aHeldMessageOnTopDoesNotHideThatMoreWasThere() {
        val held = at("held", 20).copy(autoMod = AutoModHold("held", HoldReason.Other, owner = "me"))
        assertEquals(Unseen(first = 1, count = 4, cutOff = true), ReadMark("trimmed", 50).unseenIn(listOf(held) + list))
        assertEquals(Unseen(first = 3, count = 2, cutOff = false), ReadMark("b", 200).unseenIn(listOf(held) + list))
    }
}
