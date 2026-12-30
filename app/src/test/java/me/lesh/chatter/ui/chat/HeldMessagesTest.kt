package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.eventsub.HoldReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the button for messages AutoMod holds leads, one tap after the other. */
class HeldMessagesTest {
    private fun chat(vararg held: Int, state: AutoModHold.State = AutoModHold.State.Pending) = List(100) { n ->
        ChatItem(
            id = "$n",
            channel = "forsen",
            kind = MessageKind.Chat,
            timestamp = n.toLong(),
            autoMod = if (n in held) AutoModHold("$n", HoldReason.Other, owner = "me", state = state) else null,
        )
    }

    private fun screen(newest: Int) = (newest downTo newest - 9).map { "$it" }

    @Test
    fun eachTapGoesToTheNextOneAndThenToTheOldestAgain() {
        val chat = chat(10, 40, 70)
        assertEquals("10", chat.nextHeld(screen(99))?.id)
        assertEquals("40", chat.nextHeld(screen(14))?.id)
        assertEquals("70", chat.nextHeld(screen(44))?.id)
        assertEquals("10", chat.nextHeld(screen(74))?.id)
    }

    @Test
    fun onlyThoseStillToDecideAndOffScreenCount() {
        assertEquals(listOf("10", "70"), chat(10, 40, 70).heldOffScreen(screen(44)).map { it.id })
        AutoModHold.State.entries.filter { it != AutoModHold.State.Pending }.forEach {
            assertEquals("$it", emptyList<ChatItem>(), chat(10, state = it).heldOffScreen(screen(99)))
        }
        assertNull(chat(40).nextHeld(screen(44)))
    }

    @Test
    fun aScreenWhoseMessagesAreGoneStartsAtTheOldest() {
        assertEquals("10", chat(10, 40).nextHeld(listOf("gone"))?.id)
        assertEquals("10", chat(10, 40).nextHeld(emptyList())?.id)
    }
}
