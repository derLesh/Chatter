package me.lesh.chatter.ui.chat

import androidx.compose.runtime.mutableStateOf
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Test

class HeldChatTest {
    private val latest = mutableStateOf(upTo(3))
    private val chat = HeldChat(latest)

    @Test
    fun messagesWaitUntilTheFingerLifts() {
        chat.hold()
        latest.value = upTo(500)
        assertEquals(upTo(3), chat.value)
        chat.release()
        assertEquals(upTo(500), chat.value)
    }

    @Test
    fun aMessageTheListHasNotJumpedToYetWaitsToo() {
        latest.value = upTo(4)
        chat.hold()
        assertEquals(upTo(3), chat.value)
    }

    @Test
    fun theNextTouchHoldsWhatIsOnScreenByThen() {
        chat.hold()
        chat.settled(upTo(3))
        chat.release()
        latest.value = upTo(4)
        chat.settled(upTo(4))
        chat.hold()
        latest.value = upTo(5)
        assertEquals(upTo(4), chat.value)
    }

    private fun upTo(newest: Int) = List(newest) {
        ChatItem(id = "$it", channel = "channel", kind = MessageKind.Chat, timestamp = it.toLong(), text = "")
    }
}
