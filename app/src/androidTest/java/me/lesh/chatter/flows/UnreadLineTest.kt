package me.lesh.chatter.flows

import android.content.Intent
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.chat.CHAT_LIST_TAG
import me.lesh.chatter.ui.closeWindow
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.readAsGuest
import me.lesh.chatter.ui.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The "New" line marks where the user left the chat. Turning the phone builds the activity again,
 * which is not leaving.
 *
 * Read from the view model: the chat draws no line above Chatter's own messages, the only ones a test
 * can write.
 */
@RunWith(AndroidJUnit4::class)
class UnreadLineTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun openTheChat() {
        device.setOrientationNatural()
        readAsGuest()
        runBlocking { app.container.channels.add(CHANNEL) }
        open(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        arrive("before")
        assertSeen("before")
    }

    @After
    fun closeTheChat() {
        device.unfreezeRotation()
        activityOrLeftOne()?.closeWindow()
        runBlocking { app.container.channels.remove(CHANNEL) }
        // Or the next test, which adds the channel again, could still find these messages.
        assertTrue("The channel is still open", waitFor { messages().isEmpty() })
    }

    @Test
    fun turningThePhoneDrawsNoLine() {
        assertNull("The chat was never left", readUpTo())
        turnThePhone()
        assertNull("A line although the user never left", readUpTo())
    }

    /** Most notifications go by the app's own window, live alerts by any window. */
    @Test
    fun turningThePhoneKeepsChatterOnScreen() {
        var left = false
        val watching = CoroutineScope(Dispatchers.Unconfined)
        val windows = app.container.chat.windows
        listOf(windows.appVisible, windows.anyVisible).forEach { visible ->
            watching.launch { visible.collect { if (!it) left = true } }
        }
        turnThePhone()
        watching.cancel()
        assertFalse("Chatter counted as left for a moment", left)
    }

    @Test
    fun turningThePhoneKeepsTheLine() {
        leaveTheApp()
        arrive("while away")
        open(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        assertEquals("before", readUpTo())
        // Until then, turning would leave the line where it is anyway.
        assertSeen("while away")
        turnThePhone()
        assertEquals("The line moved", "before", readUpTo())
    }

    @Test
    fun leavingRightAfterTurningDrawsTheLine() {
        val window = viewModel()
        turnThePhone()
        leaveTheApp()
        assertFalse("The chat is still watched", app.container.chat.windows.isWatching(CHANNEL))
        assertEquals("before", readUpTo(window))
    }

    private fun turnThePhone() {
        val upright = activity()
        device.setOrientationLeft()
        assertTrue("The phone did not turn", waitFor { activity().let { it != null && it !== upright } })
    }

    private fun leaveTheApp() {
        device.pressHome()
        // Not once it is paused: on its way out the chat is still on screen and read.
        assertTrue("The app is still open", waitFor { !app.container.chat.windows.anyVisible.value })
    }

    private fun open(flag: Int) {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flag))
        assertTrue("No chat", device.wait(Until.hasObject(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
        assertTrue("The open chat is not watched", waitFor { app.container.chat.windows.isWatching(CHANNEL) })
    }

    private fun arrive(text: String) {
        app.container.chat.postNotice(CHANNEL, text)
        assertTrue("The message never arrived", waitFor { messages().any { it.text == text } })
    }

    private fun assertSeen(text: String) {
        assertTrue("Not on screen: $text", device.wait(Until.hasObject(By.textContains(text)), TIMEOUT_MS))
        // The chat reports it only after it was drawn.
        SystemClock.sleep(SETTLED_MS)
    }

    private fun messages() = runBlocking { app.container.chat.shownIn(CHANNEL) }

    /** The text of the last message above the line, or null without a line. */
    private fun readUpTo(window: MainViewModel = viewModel()): String? {
        val mark = onMain { window.readMark(CHANNEL) } ?: return null
        return messages().first { it.id == mark.id }.text
    }

    private fun viewModel(): MainViewModel {
        assertTrue("No window", waitFor { activity() != null })
        return ViewModelProvider(activity() as ComponentActivity)[MainViewModel::class.java]
    }

    private companion object {
        const val CHANNEL = "chatter_test_line"
        const val SETTLED_MS = 1_000L
        const val TIMEOUT_MS = 10_000L
    }
}
