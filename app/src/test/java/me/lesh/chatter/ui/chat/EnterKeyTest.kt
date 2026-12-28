package me.lesh.chatter.ui.chat

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnterKeyTest {
    @Test
    fun enterSendsOncePerPress() {
        listOf(Key.Enter, Key.NumPadEnter).forEach { key ->
            assertEquals(EnterKey.Send, enterKey(key, KeyEventType.KeyDown, repeats = 0))
            assertEquals("held down", EnterKey.Ignore, enterKey(key, KeyEventType.KeyDown, repeats = 1))
            assertEquals("let go", EnterKey.Ignore, enterKey(key, KeyEventType.KeyUp, repeats = 0))
        }
    }

    @Test
    fun otherKeysAreLeftToTheTextField() {
        listOf(Key.A, Key.Spacebar, Key.Tab, Key.Backspace, Key.DirectionCenter).forEach { key ->
            assertNull(enterKey(key, KeyEventType.KeyDown, repeats = 0))
        }
    }
}
