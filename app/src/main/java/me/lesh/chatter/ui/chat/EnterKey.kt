package me.lesh.chatter.ui.chat

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

internal enum class EnterKey {
    Send,

    /** Taken without doing anything, so it neither breaks the line nor moves the focus. */
    Ignore,
}

/**
 * What a key does in the message being written; null leaves it to the text field. Enter sends
 * whatever else is held: Twitch's chat has no line breaks, and Shift is often still down from a "!".
 *
 * [repeats] counts up while the key is held, which sends once.
 */
internal fun enterKey(key: Key, type: KeyEventType, repeats: Int): EnterKey? = when {
    key != Key.Enter && key != Key.NumPadEnter -> null
    type == KeyEventType.KeyDown && repeats == 0 -> EnterKey.Send
    else -> EnterKey.Ignore
}
