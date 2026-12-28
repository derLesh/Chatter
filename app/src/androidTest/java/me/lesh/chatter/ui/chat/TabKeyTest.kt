package me.lesh.chatter.ui.chat

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Tab on a real keyboard in the message field. */
@RunWith(AndroidJUnit4::class)
class TabKeyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var draft by mutableStateOf(TextFieldValue("hello"))

    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun tabMovesOnFromTheMessageField() = withTheFieldFocused {
        press(KeyEvent.KEYCODE_TAB)
        assertEquals("hello", draft.text)
        assertNotNull("Nothing has the focus", focused())
        assertEquals("The focus stayed in the field", null, focused()!!.typed)
    }

    @Test
    fun shiftAndTabMoveBackFromTheMessageField() = withTheFieldFocused {
        press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        assertEquals("hello", draft.text)
        assertEquals("Above", focused()?.said)
    }

    @Test
    fun tabReachesTheButtonsAfterTheField() = withTheFieldFocused {
        val reached = List(4) {
            press(KeyEvent.KEYCODE_TAB)
            focused()?.said
        }
        assertEquals("hello", draft.text)
        // After the last one it starts over at the top.
        assertEquals(listOf("Emotes", "Send", "Below", "Above"), reached)
    }

    private fun withTheFieldFocused(test: () -> Unit) = showing({
        val context = LocalContext.current
        Column {
            Button(onClick = {}) { Text("Above") }
            InputBar(
                value = draft,
                onValueChange = { draft = it },
                enabled = true,
                replyTo = null,
                suggestions = emptyList(),
                imageLoader = remember { ImageLoader(context) },
                onSuggestion = {},
                onCancelReply = null,
                emotePicker = null,
                onSend = {},
                recentlySent = { emptyList() },
                onReuseSent = {},
            )
            Button(onClick = {}) { Text("Below") }
        }
    }) {
        screenReaderStops().single { it.typed != null }.click()
        assertEquals("hello", focused()?.typed)
        test()
    }

    private fun focused(): SemanticsNode? = screenReaderStops().singleOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

    private val SemanticsNode.typed: String? get() = config.getOrNull(SemanticsProperties.EditableText)?.text

    /** Presses the key and waits for the focus to move, which takes a slow emulator seconds. */
    private fun press(key: Int, held: Int = 0) {
        val before = focused()?.id
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            instrumentation.sendKeySync(KeyEvent(now, SystemClock.uptimeMillis(), action, key, 0, held))
        }
        while (focused().let { it == null || it.id == before } && SystemClock.uptimeMillis() < now + 15_000) SystemClock.sleep(50)
    }
}
