package me.lesh.chatter.ui.chat

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** For a text field of several lines, which would write a tab character: Tab on a real keyboard leaves it instead. */
internal fun Modifier.tabMovesFocus(focus: FocusManager): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.Tab || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    focus.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
    true
}
