package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ScheduledMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which planned messages are listed in every chat, as theirs is gone. */
class LeftBehindMessagesTest {
    private val failedInRemoved = message("failed", "forsen", failed = true)
    private val messages = listOf(failedInRemoved, message("waiting", "forsen"), message("open", "xqc", failed = true))

    private fun message(id: String, channel: String, failed: Boolean = false) =
        ScheduledMessage(id, "me", channel, "hello", sendAt = 0, failed = failed)

    @Test
    fun onlyAFailedMessageOfARemovedChannelIsLeftBehind() = assertEquals(listOf(failedInRemoved), messages.leftBehind(listOf("xqc")))

    @Test
    fun nothingIsLeftBehindOnceTheChannelIsBack() = assertEquals(emptyList<ScheduledMessage>(), messages.leftBehind(listOf("xqc", "forsen")))

    @Test
    fun nothingIsLeftBehindBeforeTheChannelsAreRead() = assertEquals(emptyList<ScheduledMessage>(), messages.leftBehind(null))
}
