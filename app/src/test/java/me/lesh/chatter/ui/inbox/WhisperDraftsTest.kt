package me.lesh.chatter.ui.inbox

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.ui.SavedRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperDraftsTest {
    private val friend = WhisperPartner("friend", "7")
    private val drafts = WhisperDrafts()

    private fun text(text: String) = TextFieldValue(text, TextRange(text.length))

    /** The drafts after Android ended the process in the background. */
    private fun restarted(room: SavedRoom = SavedRoom()) = WhisperDrafts().apply { drafts.save(room)?.let(::restore) }

    @Test
    fun aWhisperBegunIsThereAgainAfterTheProcessEnded() {
        drafts["me", friend] = TextFieldValue("see you \"soon\"\n😂", TextRange(3, 7))
        val after = restarted()["me", friend]
        assertEquals("see you \"soon\"\n😂", after.text)
        assertEquals(TextRange(3, 7), after.selection)
    }

    @Test
    fun twoAccountsKeepTheirOwnDraftsForTheSamePerson() {
        drafts["me", friend] = text("as me")
        drafts["second", friend] = text("as second")
        val after = restarted()
        assertEquals("as me", after["me", friend].text)
        assertEquals("as second", after["second", friend].text)
        assertEquals("", after["third", friend].text)
    }

    @Test
    fun aDraftBegunBeforeTheUserIdWasKnownIsStillFound() {
        drafts["me", friend.copy(userId = null)] = text("hello")
        assertEquals("hello", restarted()["me", friend].text)
    }

    @Test
    fun nothingWrittenSavesNothing() {
        drafts["me", friend] = text("hello")
        drafts["me", friend] = text(" ")
        assertNull(drafts.save())
    }

    @Test
    fun anAccountTakenOffThePhoneLosesItsDrafts() {
        drafts["gone", friend] = text("private")
        drafts["me", friend] = text("stays")
        drafts.keepAccounts(listOf("me"))
        assertEquals("", drafts["gone", friend].text)
        assertEquals("stays", drafts["me", friend].text)
    }

    @Test
    fun theOldestAreLeftOutWhenThereIsTooMuchToSave() {
        val long = "x".repeat(10_000)
        repeat(7) { drafts["me", WhisperPartner("user$it", "$it")] = text(long) }
        drafts["me", WhisperPartner("user0", "0")] = text(long + "y")
        drafts["me", friend] = text("newest")
        val after = restarted(SavedRoom(50_000))
        val kept = (0..6).filter { after["me", WhisperPartner("user$it", "$it")].text.isNotEmpty() }
        assertEquals(listOf(0, 4, 5, 6), kept)
        assertEquals("newest", after["me", friend].text)
    }

    @Test
    fun aTextTooLongToSaveDoesNotTakeTheOthersAlong() {
        drafts["me", friend] = text("hello")
        drafts["me", WhisperPartner("other", "8")] = text("x".repeat(SavedRoom.CHARS + 1))
        assertTrue(drafts.save()!!.length < 1_000)
        assertEquals("hello", restarted()["me", friend].text)
    }

    @Test
    fun somethingElseInTheSavedStateIsIgnored() {
        drafts.restore("not json")
        assertTrue(drafts.isEmpty)
    }
}
