package me.lesh.chatter.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import coil3.ImageLoader
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiGroup
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The delete key of the emote picker, which lies over the emotes. */
@RunWith(AndroidJUnit4::class)
class EmotePickerDeleteKeyTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val emoji = (0x1F600..0x1F64F).map { Emoji(String(Character.toChars(it)), EmojiGroup.Smileys, listOf("emoji$it")) }

    private var typed by mutableStateOf(TextFieldValue(""))
    private var picked = 0
    private var deleted = 0

    private fun showingPicker(test: () -> Unit) = showing({
        val context = LocalContext.current
        EmotePicker(
            emotes = emptyList(),
            owners = emptyMap(),
            emoji = emoji,
            recent = emoji.map { it.value },
            imageLoader = remember { ImageLoader(context) },
            typed = { typed },
            onPick = {},
            onPickEmoji = { picked++ },
            onDeleteBackward = { deleted++ },
            onReload = {},
            modifier = Modifier.fillMaxWidth().height(300.dp),
        )
    }, test)

    private fun key(label: Int = R.string.emotes_delete_last): SemanticsNode = screenReaderStops().single { it.said == app.getString(label) }

    private fun tapKey(label: Int = R.string.emotes_delete_last) {
        val at = key(label).boundsInWindow.center
        UiDevice.getInstance(instrumentation).click(at.x.toInt(), at.y.toInt())
        SystemClock.sleep(500)
    }

    @Test
    fun aTapOnTheGrayKeyDoesNotPickTheEmoteBehindIt() = showingPicker {
        tapKey()
        assertEquals("picked and deleted", 0 to 0, picked to deleted)
        instrumentation.runOnMainSync { typed = TextFieldValue("hi", TextRange(2)) }
        tapKey()
        assertEquals("picked and deleted", 0 to 1, picked to deleted)
        instrumentation.runOnMainSync { typed = TextFieldValue("hi", TextRange(0, 2)) }
        SystemClock.sleep(500)
        tapKey(R.string.emotes_delete_selected)
        assertEquals("picked and deleted", 0 to 2, picked to deleted)
    }

    @Test
    fun theLastRowScrollsClearOfTheKey() = showingPicker {
        val grid = screenReaderStops().first { SemanticsActions.ScrollBy in it.config && it.holdsEmoji() }
        instrumentation.runOnMainSync { grid.config[SemanticsActions.ScrollBy].action!!(0f, 100_000f) }
        SystemClock.sleep(2_000)
        val last = screenReaderStops().last { it.said == ":${emoji.last().shortcodes.single()}:" }
        assertTrue("${last.boundsInWindow} is behind ${key().boundsInWindow}", last.boundsInWindow.bottom <= key().boundsInWindow.top)
    }

    private fun SemanticsNode.holdsEmoji() = children.any { it.said.startsWith(":emoji") }
}
