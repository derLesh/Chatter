package me.lesh.chatter.ui.chat

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.MainActivity
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.closeWindow
import me.lesh.chatter.ui.inbox.PlainWhisperChat
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.openWindow
import me.lesh.chatter.ui.semanticsNodes
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * What the sheet of a reply conversation and a whisper conversation show while new messages come,
 * both longer than the screen.
 */
@RunWith(Parameterized::class)
class NewestInViewTest(private val list: ShownList) {
    enum class ShownList { Sheet, Whispers }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { answer(it) })
    private lateinit var activity: MainActivity

    private val newest get() = messages.value.size - 1

    @Before
    fun open() {
        activity = openWindow()
        val imageLoader = ImageLoader(activity)
        instrumentation.runOnMainSync {
            activity.setContent {
                ChatterTheme {
                    when (list) {
                        ShownList.Sheet -> Sheet(imageLoader)
                        ShownList.Whispers -> Whispers()
                    }
                }
            }
        }
        SystemClock.sleep(SHOWN_MS)
        assertNotNull("Did not open at the newest message", find(newest))
        assertNull("Shorter than the screen", find(0))
    }

    @Composable
    private fun Sheet(imageLoader: ImageLoader) = ThreadSheet(
        threadId = ROOT,
        following = null,
        onFollow = {},
        messages = messages,
        style = rememberChatStyle(Settings(), emptyMap()),
        imageLoader = imageLoader,
        partners = emptyMap(),
        onAnswer = {},
        onDismiss = {},
        input = { Spacer(Modifier.height(80.dp)) },
    )

    @Composable
    private fun Whispers() {
        val shown by messages.collectAsState()
        PlainWhisperChat(
            messages = shown.asReversed().map {
                // A whisper keeps its id when Twitch accepts it.
                InboxWhisper(it.listKey, "chatter", displayName = "Chatter", text = it.text, timestamp = it.timestamp, outgoing = it.isOwn)
            },
            input = { Spacer(Modifier.height(80.dp)) },
        )
    }

    @After
    fun close() {
        activity.closeWindow()
    }

    @Test
    fun newMessagesComeIntoView() {
        for (count in listOf(1, 1, 3, 30)) {
            arrive(count)
            assertNotNull("$count new ones stayed out of sight", find(newest))
        }
    }

    @Test
    fun messagesRightAfterEachOtherComeIntoView() {
        for (gapMs in listOf(0L, 10L, 30L, 60L)) {
            repeat(8) {
                messages.value += answer(newest + 1)
                SystemClock.sleep(gapMs)
            }
            SystemClock.sleep(SETTLED_MS * 2)
            assertNotNull("Stopped following when one came every $gapMs ms", find(newest))
        }
    }

    @Test
    fun aNudgeIsNotReadingFurtherUp() {
        val row = newest - 3
        val rested = checkNotNull(find(row)).top
        val drag = Drag(middle())
        // Past the touch slop and back again, until only a little is missing.
        repeat(12) { drag.moveBy(10f) }
        while (checkNotNull(find(row)).top > rested + NUDGE_PX) drag.moveBy(-4f)
        SystemClock.sleep(SETTLED_MS)
        drag.lift()
        assertTrue("Not nudged at all", checkNotNull(find(row)).top > rested)
        arrive(1)
        assertNotNull("Stayed out of sight after a nudge", find(newest))
    }

    @Test
    fun aMessageDuringADragAtTheBottomComesIntoViewAfterIt() {
        val drag = Drag(middle())
        repeat(6) { drag.moveBy(-10f) }
        arrive(1)
        drag.lift()
        assertNotNull("Out of sight after the drag", find(newest))
        arrive(1)
        assertNotNull("Stopped following", find(newest))
    }

    @Test
    fun whoReadsFurtherUpStaysThereUntilTheySendSomething() {
        val row = scrollUp()
        val place = find(row)
        arrive(2)
        assertEquals(place, find(row))

        arrive(1, own = true)
        assertNotNull("The own one stayed out of sight", find(newest))

        val rowAgain = scrollUp()
        val placeAgain = find(rowAgain)
        val sent = messages.value.last()
        show(messages.value.dropLast(1) + sent.copy(id = "from Twitch", sentAs = sent.id))
        assertEquals("Moved when Twitch confirmed it", placeAgain, find(rowAgain))
    }

    @Test
    fun aRemovedMessageMovesNobody() {
        arrive(1, own = true)
        arrive(1)
        val row = scrollUp()
        val place = find(row)
        show(messages.value.dropLast(1))
        assertEquals("Moved to the own one that is the newest again", place, find(row))
    }

    @Test
    fun theListFollowsOnAfterTheNewestIsRemoved() {
        show(messages.value.dropLast(1))
        assertNotNull("Not at the newest after the removal", find(newest))
        arrive(1)
        assertNotNull("Stopped following", find(newest))
    }

    private fun arrive(count: Int, own: Boolean = false) {
        show(messages.value + List(count) { answer(messages.value.size + it, own) })
    }

    private fun show(list: List<ChatItem>) {
        messages.value = list
        SystemClock.sleep(SETTLED_MS)
    }

    /** Leaves the newest answer behind, and returns one that is on screen now. */
    private fun scrollUp(): Int {
        val drag = Drag(middle())
        repeat(20) { drag.moveBy(25f) }
        // The finger rests before it lifts, so nothing goes on by itself.
        SystemClock.sleep(SETTLED_MS)
        drag.moveBy(1f)
        drag.lift()
        assertNull("Did not scroll up", find(newest))
        return checkNotNull((newest downTo 0).firstOrNull { find(it) != null }) - 2
    }

    private fun middle(): Offset = checkNotNull(find(newest - 5)).center

    private inner class Drag(private var at: Offset) {
        private val downAt = SystemClock.uptimeMillis()

        init {
            send(MotionEvent.ACTION_DOWN)
        }

        fun moveBy(y: Float) {
            at += Offset(0f, y)
            send(MotionEvent.ACTION_MOVE)
            SystemClock.sleep(FRAME_MS)
        }

        fun lift() {
            send(MotionEvent.ACTION_UP)
            SystemClock.sleep(SETTLED_MS)
        }

        private fun send(action: Int) {
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            // To the sheet's own window; the activity's never gets its touches.
            instrumentation.runOnMainSync { windows().last().dispatchTouchEvent(event) }
            event.recycle()
        }
    }

    private fun windows(): List<View> = WindowInspector.getGlobalWindowViews()

    private fun find(number: Int): Rect? = onMain {
        windows().last().semanticsNodes()
            .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("answer $number.") } == true }
            ?.boundsInWindow
            ?.takeIf { it.height > 0 }
    }

    private fun answer(number: Int, own: Boolean = false) = chatMessage(number, "answer $number.")
        .copy(isOwn = own, reply = ReplyInfo(ROOT, "chatter", "Chatter", "question", threadId = ROOT))

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun lists() = ShownList.entries

        private const val ROOT = "root"
        private const val FILLED = 60
        private const val SHOWN_MS = 2_000L
        private const val SETTLED_MS = 500L
        private const val FRAME_MS = 16L
        private const val NUDGE_PX = 12f
    }
}
