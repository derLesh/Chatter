package me.lesh.chatter.ui.chat

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.inWindow
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.semanticsNodes
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** How many rows a chat read further up keeps built while messages arrive below them. */
@RunWith(AndroidJUnit4::class)
class RowsOutOfSightTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { chatMessage(it) })

    @Test
    fun afterScrollingUp() = inChat { chat ->
        chat.drag(by = 900f)
        chat.assertBuildsOnlyWhatIsNear()
    }

    @Test
    fun afterScrollingUpAndPartOfTheWayBack() = inChat { chat ->
        chat.drag(by = 900f)
        chat.drag(by = -300f)
        chat.assertBuildsOnlyWhatIsNear()
    }

    @Test
    fun whereTheChatWasLeft() {
        val left = messages.value[READ]
        inChat(ReadingPlace(left.listKey, left.timestamp, offset = 0, newestWhenLeft = null)) { it.assertBuildsOnlyWhatIsNear() }
    }

    private fun inChat(place: ReadingPlace? = null, test: (Chat) -> Unit) = inWindow { activity ->
        val imageLoader = ImageLoader(activity)
        instrumentation.runOnMainSync {
            activity.setContent {
                ChatterTheme {
                    ChatList(
                        messages = messages,
                        style = rememberChatStyle(Settings(), emptyMap()),
                        imageLoader = imageLoader,
                        onGesture = { _, _ -> },
                        modifier = Modifier.fillMaxSize(),
                        place = place,
                    )
                }
            }
        }
        SystemClock.sleep(SETTLED_MS)
        test(Chat(activity.findViewById(android.R.id.content)))
    }

    private inner class Chat(private val content: View) {
        fun assertBuildsOnlyWhatIsNear() {
            val built = rowsBuilt()
            val place = placeOf(READ)
            assertNotNull("Message $READ is not on screen", place)
            repeat(ARRIVALS) {
                instrumentation.runOnMainSync {
                    val next = messages.value.size
                    messages.value += List(PER_ARRIVAL) { chatMessage(next + it) }
                }
                SystemClock.sleep(50)
            }
            SystemClock.sleep(SETTLED_MS)
            assertEquals("The chat moved", place, placeOf(READ))
            assertTrue("$built rows were built, now ${rowsBuilt()}", rowsBuilt() <= built + NEAR)
        }

        /** Moves the chat by [by] pixels and rests there, so that it does not fling. */
        fun drag(by: Float) {
            val from = content.height / 2f - by / 2
            val downAt = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float) {
                val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, content.width / 2f, y, 0)
                instrumentation.runOnMainSync { content.dispatchTouchEvent(event) }
                event.recycle()
                SystemClock.sleep(16)
            }
            send(MotionEvent.ACTION_DOWN, from)
            repeat(20) { send(MotionEvent.ACTION_MOVE, from + by * (it + 1) / 20) }
            repeat(10) { send(MotionEvent.ACTION_MOVE, from + by) }
            send(MotionEvent.ACTION_UP, from + by)
            SystemClock.sleep(SETTLED_MS)
        }

        private fun placeOf(message: Int): Offset? = onMain { rows()[message]?.positionInRoot }

        private fun rowsBuilt(): Int = onMain { rows().size }

        /** By the number of their message. Compose lists the rows it keeps built out of sight too. */
        private fun rows(): Map<Int, SemanticsNode> = content.semanticsNodes().mapNotNull { node ->
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
            MESSAGE.find(text)?.let { it.groupValues[1].toInt() to node }
        }.toMap()
    }

    private companion object {
        val MESSAGE = Regex("message ([0-9]+)\\.")
        const val FILLED = 100

        /** On screen in all tests, as they scroll up less than half a screen. */
        const val READ = FILLED / 2
        const val ARRIVALS = 20
        const val PER_ARRIVAL = 10

        /** How many more may be built, for scrolling on. */
        const val NEAR = 10
        const val SETTLED_MS = 1_000L
    }
}
