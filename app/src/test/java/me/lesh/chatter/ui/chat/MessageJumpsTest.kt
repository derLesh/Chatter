package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Whether a jump finds its message, whenever the chat's list gets it. */
class MessageJumpsTest {
    private fun message(id: String) = ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = 0)

    private val before = listOf(message("a"), message("b"))
    private val withMention = before + message("mention")

    private val lists = MutableStateFlow(before)
    private val historyLoading = MutableStateFlow(false)

    @Test
    fun aMessageFromTheBackgroundIsFoundOnceTheOldListCaughtUp() = runTest {
        launch {
            delay(100)
            lists.value = withMention
        }
        assertEquals(withMention, awaitListWith("mention", lists, historyLoading))
    }

    @Test
    fun aMessageIsFoundInTheHistoryHoweverLongItLoads() = runTest {
        lists.value = emptyList()
        historyLoading.value = true
        launch {
            delay(1_000)
            lists.value = before
            delay(7_000)
            historyLoading.value = false
            delay(100)
            lists.value = withMention
        }
        assertEquals(withMention, awaitListWith("mention", lists, historyLoading))
    }

    @Test
    fun aMessageAlreadyThereDoesNotWaitForTheHistory() = runTest {
        lists.value = withMention
        historyLoading.value = true
        assertEquals(withMention, awaitListWith("mention", lists, historyLoading))
        assertEquals(0, testScheduler.currentTime)
    }

    @Test
    fun aMessageThatNeverComesIsGone() = runTest {
        assertNull(awaitListWith("trimmed", lists, historyLoading))
    }
}
