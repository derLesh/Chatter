package me.lesh.chatter.ui.chat

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The keyboard button of the emote picker, with a keyboard on the screen and with a real one. */
@RunWith(AndroidJUnit4::class)
class EmotePickerKeyboardTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun theButtonBringsTheKeyboardInPlaceOfThePicker() = theButtonClosesThePicker(keyboardOnScreen = true)

    @Test
    fun theButtonClosesThePickerWithARealKeyboard() = theButtonClosesThePicker(keyboardOnScreen = false)

    @OptIn(ExperimentalComposeUiApi::class)
    private fun theButtonClosesThePicker(keyboardOnScreen: Boolean) {
        var draft by mutableStateOf(TextFieldValue(""))
        var keyboardSeen = false
        showing({
            val context = LocalContext.current
            val input = @Composable {
                InputBar(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = true,
                    replyTo = null,
                    suggestions = emptyList(),
                    imageLoader = remember { ImageLoader(context) },
                    onSuggestion = {},
                    onCancelReply = null,
                    emotePicker = { modifier, _ -> Box(modifier) { Text("All emotes") } },
                    onSend = {},
                    recentlySent = { emptyList() },
                    onReuseSent = {},
                )
            }
            if (WindowInsets.ime.getBottom(LocalDensity.current) > 0) SideEffect { keyboardSeen = true }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                if (keyboardOnScreen) input() else WithRealKeyboard(input)
            }
        }) {
            fun picker() = screenReaderStops().any { it.said == "All emotes" }
            buttons().single { it.said == app.getString(R.string.emotes) }.click()
            SystemClock.sleep(1_500)
            assertTrue("The picker did not open", picker())
            buttons().single { it.said == app.getString(R.string.input_keyboard) }.click()
            SystemClock.sleep(4_000)
            assumeTrue("This phone shows no keyboard on the screen", keyboardSeen || !keyboardOnScreen)
            assertFalse("A keyboard came to the screen", keyboardSeen && !keyboardOnScreen)
            assertFalse("The picker is still open", picker())
        }
    }

    /** The field gets the focus, but Android leaves the keyboard on the screen away. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun WithRealKeyboard(content: @Composable () -> Unit) {
        val configuration = Configuration(LocalConfiguration.current).apply {
            keyboard = Configuration.KEYBOARD_QWERTY
            hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
        }
        CompositionLocalProvider(LocalConfiguration provides configuration) {
            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }, content)
        }
    }
}
