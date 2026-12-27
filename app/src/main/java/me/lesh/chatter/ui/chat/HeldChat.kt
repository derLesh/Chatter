package me.lesh.chatter.ui.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import me.lesh.chatter.chat.ChatItem

/**
 * The messages a chat shows: the [latest], except while a finger is on the chat. A new message would
 * push the row out from under the finger, and Compose then drops the tap or hold.
 */
internal class HeldChat(private val latest: State<List<ChatItem>>) : State<List<ChatItem>> {
    private var held by mutableStateOf<List<ChatItem>?>(null)

    // Derived, so a touch without a new message composes nothing again.
    override val value by derivedStateOf(referentialEqualityPolicy()) { held ?: latest.value }
    val isHeld get() = held != null

    /**
     * What the finger sees. A new message is laid out a moment before the list jumps to it, and a
     * finger that comes down in between goes for a row the jump would still move.
     */
    private var onScreen: List<ChatItem> = value

    fun settled(items: List<ChatItem>) {
        if (!isHeld) onScreen = items
    }

    fun hold() {
        held = onScreen
    }

    fun release() {
        held = null
    }
}

/** Holds [chat] while a finger is down, until it [scrolls]: then the rows no longer move with new messages. */
internal fun Modifier.holdsStill(chat: HeldChat, scrolls: () -> Boolean): Modifier = pointerInput(chat) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        chat.hold()
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (scrolls()) chat.release()
            } while (event.changes.any { it.pressed })
        } finally {
            chat.release()
        }
    }
}
