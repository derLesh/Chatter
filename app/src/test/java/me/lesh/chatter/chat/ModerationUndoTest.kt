package me.lesh.chatter.chat

import me.lesh.chatter.auth.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModerationUndoTest {
    private val mod = Account(login = "mod", userId = "1", token = "token-1", refreshToken = null, expiresAt = 0)
    private val worked = CommandOutcome("", worked = true)

    @Test
    fun aBanIsTakenBackByAnUnbanAsTheSameAccount() {
        val undo = ModerationUndo.after("forsen", ChatCommand.Ban("viewer", null), worked, "Viewer", mod)!!
        assertEquals(ChatCommand.Unban("viewer"), undo.command)
        assertEquals("forsen", undo.channel)
        assertEquals("Viewer", undo.name)
        assertSame(mod, undo.account)
        assertFalse(undo.timeout)
    }

    @Test
    fun aTimeoutIsTakenBackByAnUnbanToo() {
        val undo = ModerationUndo.after("forsen", ChatCommand.Timeout("viewer", 600, null), worked, "Viewer", mod)!!
        assertEquals(ChatCommand.Unban("viewer"), undo.command)
        assertTrue(undo.timeout)
    }

    @Test
    fun aBanTwitchRefusedOffersNoUndo() {
        assertNull(ModerationUndo.after("forsen", ChatCommand.Ban("viewer", null), CommandOutcome("", worked = false), "Viewer", mod))
    }

    @Test
    fun withoutAnAccountNothingCanBeTakenBack() {
        assertNull(ModerationUndo.after("forsen", ChatCommand.Ban("viewer", null), worked, "Viewer", account = null))
    }

    @Test
    fun otherCommandsOfferNoUndo() {
        assertNull(ModerationUndo.after("forsen", ChatCommand.Delete("message"), worked, "Viewer", mod))
        assertNull(ModerationUndo.after("forsen", ChatCommand.Unban("viewer"), worked, "Viewer", mod))
    }
}
