package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.MainActivity
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A message sent from this window takes the chat to the newest one, wherever it was read, and from
 * there it follows. The user's own message from elsewhere, or with the setting off, moves nothing.
 */
@RunWith(AndroidJUnit4::class)
class NewestAfterSendingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val messages = MutableStateFlow(List(LOADED) { message(it) })
    private var smooth by mutableStateOf(false)
    private var chatShown by mutableStateOf(true)
    private var jumpTo by mutableStateOf<String?>(null)
    private var sentHere by mutableStateOf<String?>(null)
    private var place: ReadingPlace? = null
    private lateinit var activity: MainActivity

    @Before
    fun openTheChat() {
        Configurator.getInstance().waitForIdleTimeout = 0
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val imageLoader = ImageLoader(activity)
        change {
            activity.setContent {
                ChatterTheme {
                    if (chatShown) ChatList(
                        messages = messages,
                        style = rememberChatStyle(Settings(), emptyMap()),
                        imageLoader = imageLoader,
                        onGesture = { _, _ -> },
                        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                        smoothScrolling = smooth,
                        place = place,
                        onLeave = { place = it },
                        sentHere = sentHere,
                        onSentShown = { sentHere = null },
                        jumpTo = jumpTo,
                        onJumped = { jumpTo = null },
                    )
                }
            }
        }
    }

    @After
    fun closeTheWindow() {
        instrumentation.runOnMainSync { activity.finish() }
        // The benchmark runner brings back its own activity before the next test, and waits 45
        // seconds for nothing while this one is still closing.
        waitFor(CLOSED_MS) { activity.isDestroyed }
    }

    @Test
    fun aMessageSentFurtherUpLeadsToTheNewest() = withAndWithoutSmoothScrolling {
        for (goUp in listOf(::scrollUp, ::jumpUp)) {
            goUp()
            change { sentHere = "${messages.value.size + OTHERS}" }
            assertStays()
            arrive(own = true)
            assertFollows()

            goUp()
            arrive(own = true)
            assertTrue("Moved without the setting", offersTheWayBack())
            // The send screen for pictures says so only once the message is in the chat.
            change { sentHere = messages.value.last().id }
            assertFollows()
        }
    }

    @Test
    fun aMessageThatArrivedOffScreenLeadsToTheNewestOnReturn() = withAndWithoutSmoothScrolling {
        scrollUp()
        change {
            sentHere = "${messages.value.size}"
            chatShown = false
        }
        repeat(100) { arrive(own = it == 0) }
        change { chatShown = true }
        assertFollows()

        scrollUp()
        assertStays()
    }

    private fun withAndWithoutSmoothScrolling(test: () -> Unit) = listOf(false, true).forEach {
        change { smooth = it }
        test()
    }

    private fun scrollUp() {
        val x = device.displayWidth / 2
        repeat(2) { device.swipe(x, device.displayHeight * 3 / 10, x, device.displayHeight * 7 / 10, 12) }
        SystemClock.sleep(SETTLED_MS)
        assertTrue("Did not scroll up", offersTheWayBack())
    }

    private fun jumpUp() {
        change { jumpTo = "${messages.value.size - 200}" }
        assertTrue("Did not jump", offersTheWayBack())
    }

    private fun arrive(own: Boolean) = instrumentation.runOnMainSync { messages.value += message(messages.value.size, own) }

    private fun assertStays() {
        repeat(OTHERS) { arrive(own = false) }
        SystemClock.sleep(SETTLED_MS)
        assertTrue("Moved by someone else's message", offersTheWayBack())
    }

    private fun assertFollows() {
        assertTrue("Did not go to the newest", waitFor { !offersTheWayBack() })
        assertNull("Would go there once more", sentHere)
        repeat(60) {
            arrive(own = false)
            SystemClock.sleep(20)
        }
        val newest = messages.value.last().text
        assertTrue("Does not follow", waitFor { device.hasObject(By.textContains(newest)) })
        assertEquals(false, offersTheWayBack())
    }

    /** By its class, as its text is not in the accessibility tree. */
    private fun offersTheWayBack() = device.hasObject(By.pkg(activity.packageName).clazz("android.widget.Button"))

    private fun change(change: () -> Unit) {
        instrumentation.runOnMainSync(change)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun waitFor(timeoutMs: Long = TIMEOUT_MS, condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private fun message(number: Int, own: Boolean = false): ChatItem {
        val text = "message $number."
        return ChatItem(
            id = "$number", channel = "channel", kind = MessageKind.Chat, timestamp = number.toLong(), login = "chatter",
            displayName = "Chatter", text = text, body = MessageBody.of(listOf(Segment.Text(text))), isOwn = own,
        )
    }

    private companion object {
        const val LOADED = 400
        const val OTHERS = 3
        const val SETTLED_MS = 800L
        const val TIMEOUT_MS = 5_000L
        const val CLOSED_MS = 12_000L
    }
}
