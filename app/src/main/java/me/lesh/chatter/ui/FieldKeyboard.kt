package me.lesh.chatter.ui

import android.view.inputmethod.InputConnection
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Deletes text the way the keyboard does. Compose restarts the keyboard when the app sets another
 * text, which loses the letters typed at that moment or brings the old text back. The text field
 * has to sit in an `InterceptPlatformTextInput` with this.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class FieldKeyboard : PlatformTextInputInterceptor {
    private var connection: InputConnection? = null

    override suspend fun interceptStartInputMethod(request: PlatformTextInputMethodRequest, nextHandler: PlatformTextInputSession): Nothing {
        var latest: InputConnection? = null
        try {
            nextHandler.startInputMethod { outAttributes ->
                request.createInputConnection(outAttributes).also {
                    latest = it
                    connection = it
                }
            }
        } finally {
            // Another field with this may have started before this one ended.
            if (connection === latest) connection = null
        }
    }

    /** Deletes the first [length] characters of [text], the field's; does nothing without a keyboard. */
    fun deleteStart(text: TextFieldValue, length: Int) {
        connection?.run {
            // In one batch, so the field sees a single change.
            beginBatchEdit()
            finishComposingText()
            setSelection(length, length)
            deleteSurroundingText(length, 0)
            setSelection((text.selection.start - length).coerceAtLeast(0), (text.selection.end - length).coerceAtLeast(0))
            endBatchEdit()
        }
    }
}
