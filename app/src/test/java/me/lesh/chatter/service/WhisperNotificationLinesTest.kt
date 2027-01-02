package me.lesh.chatter.service

import me.lesh.chatter.chat.InboxWhisper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperNotificationLinesTest {
    private var time = 0L

    /** Oldest first here, newest first as the inbox keeps them. */
    private fun conversation(vararg whispers: InboxWhisper) = whispers.reversed()

    private fun theirs(text: String, read: Boolean = false) =
        InboxWhisper(id = text, login = "friend", displayName = "Friend", text = text, timestamp = time++, read = read)

    private fun mine(text: String) =
        InboxWhisper(id = text, login = "friend", displayName = "Friend", text = text, timestamp = time++, read = true, outgoing = true)

    private fun texts(whispers: List<InboxWhisper>) = whispers.map { it.text }

    @Test
    fun startsAtTheOldestUnreadWhisperAndKeepsTheAnswersAfterIt() {
        val lines = whisperNotificationLines(
            conversation(theirs("old", read = true), mine("my old answer"), theirs("new"), mine("my answer"), theirs("newer")),
        )
        assertEquals(listOf("new", "my answer", "newer"), texts(lines))
    }

    @Test
    fun anAnswerFromTheNotificationStaysWhileTheWhisperIsUnread() {
        val lines = whisperNotificationLines(conversation(theirs("hi"), mine("hello")))
        assertEquals(listOf("hi", "hello"), texts(lines))
    }

    @Test
    fun showsNothingOnceEverythingIsRead() {
        assertEquals(emptyList<InboxWhisper>(), whisperNotificationLines(conversation(theirs("hi", read = true), mine("hello"))))
        assertEquals(emptyList<InboxWhisper>(), whisperNotificationLines(emptyList()))
    }

    @Test
    fun keepsOnlyTheNewestLines() {
        val lines = whisperNotificationLines(conversation(*Array(10) { theirs("w$it") }), max = 3)
        assertEquals(listOf("w7", "w8", "w9"), texts(lines))
    }

    @Test
    fun aFailedAnswerToAReadConversationStaysWhenTheInboxChanges() {
        assertTrue(whisperNotificationStays(hasLines = false, hadLines = false, failsNow = true, hasFailures = true))
        assertTrue(whisperNotificationStays(hasLines = false, hadLines = false, failsNow = false, hasFailures = true))
    }

    @Test
    fun readingTheWhispersTakesTheNotificationAway() {
        assertFalse(whisperNotificationStays(hasLines = false, hadLines = true, failsNow = false, hasFailures = false))
        assertFalse(whisperNotificationStays(hasLines = false, hadLines = true, failsNow = false, hasFailures = true))
    }

    @Test
    fun anAnswerThatWentOutAfterAllTakesItsNotificationAway() {
        assertFalse(whisperNotificationStays(hasLines = false, hadLines = false, failsNow = true, hasFailures = false))
        assertFalse(whisperNotificationStays(hasLines = false, hadLines = false, failsNow = false, hasFailures = false))
    }
}
