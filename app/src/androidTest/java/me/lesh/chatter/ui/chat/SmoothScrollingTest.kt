package me.lesh.chatter.ui.chat

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Where the rows are drawn while messages arrive, frame by frame, with smooth scrolling on and off. */
@RunWith(AndroidJUnit4::class)
class SmoothScrollingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { message(it) })

    /** The login screen moves all the time, and a test waits for the screen to come to rest. */
    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aNewMessageMovesTheRowsUp() = inChat(smooth = true) { chat ->
        assumeTrue("Animations are off on this phone", ValueAnimator.areAnimatorsEnabled())
        val drawn = chat.drawnWhile { arrive(1) }
        assertTrue("Jumped: $drawn", between(drawn).isNotEmpty())
        assertEquals("Moved back: $drawn", drawn.sortedDescending(), drawn)
    }

    @Test
    fun withoutSmoothScrollingTheRowsJump() = inChat(smooth = false) { chat ->
        val drawn = chat.drawnWhile { arrive(1) }
        assertTrue("Never moved: $drawn", drawn.last() < drawn.first())
        assertEquals("Moved: $drawn", emptyList<Float>(), between(drawn))
    }

    @Test
    fun manyMessagesAtOnceJump() = inChat(smooth = true) { chat ->
        val drawn = chat.drawnWhile { arrive(12) }
        assertEquals("Moved: $drawn", emptyList<Float>(), between(drawn))
    }

    @Test
    fun aFingerStopsTheRowsUntilItLifts() = inChat(smooth = true) { chat ->
        assumeTrue("Animations are off on this phone", ValueAnimator.areAnimatorsEnabled())
        val drawn = chat.drawnWhile(touchOnTheWay = true) { arrive(1) }
        val rested = between(drawn).filter { it == chat.underFinger }
        assertTrue("Did not stop at ${chat.underFinger}: $drawn", rested.isNotEmpty())
        assertTrue("Did not go on: $drawn", drawn.last() < rested.last())
        assertEquals("Moved back: $drawn", drawn.sortedDescending(), drawn)
    }

    @Test
    fun scrollingUpAfterRestingAFingerStaysThere() = inChat(smooth = true) { chat ->
        val before = messages.value.last().text
        chat.touch(MotionEvent.ACTION_DOWN, 0f)
        repeat(3) {
            instrumentation.runOnMainSync { arrive(1) }
            SystemClock.sleep(100)
        }
        repeat(20) {
            chat.touch(MotionEvent.ACTION_MOVE, (it + 1) * 20f)
            SystemClock.sleep(16)
        }
        // At rest, so that it does not fling.
        repeat(5) {
            SystemClock.sleep(50)
            chat.touch(MotionEvent.ACTION_MOVE, 400f)
        }
        val held = chat.topNow(before)
        chat.touch(MotionEvent.ACTION_UP, 400f)
        SystemClock.sleep(SETTLED_MS)
        assertEquals(held, chat.topNow(before))
    }

    @Test
    fun aChatThatDoesNotFillTheScreenFollowsManyMessagesAtOnce() {
        for (smooth in listOf(false, true)) for (before in listOf(1, 12)) {
            messages.value = List(before) { message(it) }
            inChat(smooth) { chat ->
                for (count in listOf(MORE_THAN_A_SCREEN, 1)) {
                    instrumentation.runOnMainSync { arrive(count) }
                    SystemClock.sleep(SETTLED_MS)
                    assertTrue("Stopped following, smooth=$smooth, before=$before, count=$count", chat.shows(messages.value.last().text))
                }
            }
        }
    }

    @Test
    fun aChatThatFillsUpMessageByMessageIsFollowed() {
        for (smooth in listOf(false, true)) {
            messages.value = List(1) { message(it) }
            inChat(smooth) { chat ->
                repeat(MORE_THAN_A_SCREEN) {
                    instrumentation.runOnMainSync { arrive(1) }
                    SystemClock.sleep(100)
                }
                SystemClock.sleep(SETTLED_MS)
                assertTrue("Stopped following, smooth=$smooth", chat.shows(messages.value.last().text))
            }
        }
    }

    private fun arrive(count: Int) {
        val next = messages.value.size
        messages.value += List(count) { message(next + it) }
    }

    /** What was drawn on the way from the first place to the last. */
    private fun between(drawn: List<Float>) = drawn.filter { it < drawn.first() - 1 && it > drawn.last() + 1 }

    private fun inChat(smooth: Boolean, test: (Chat) -> Unit) {
        // Not an ActivityScenario: closing one takes 45 seconds here, as the activity it opens for
        // that crashes without the test library, which only the app's APK has.
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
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
                            smoothScrolling = smooth,
                        )
                    }
                }
            }
            SystemClock.sleep(SETTLED_MS)
            test(Chat(activity.findViewById(android.R.id.content)))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            // The benchmark runner brings back its own activity before the next test, and waits
            // 45 seconds for nothing while this one is still closing.
            val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
            while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
        }
    }

    private inner class Chat(private val content: View) {
        /** Where the row was after the finger had rested on it for a while. */
        var underFinger: Float? = null
        private var downAt = 0L

        /** The top of the row that is the newest now, in every frame drawn during and after [change]. */
        fun drawnWhile(touchOnTheWay: Boolean = false, change: () -> Unit): List<Float> {
            val row = messages.value.last().text
            val drawn = mutableListOf<Float>()
            var touched = !touchOnTheWay
            val onDraw = ViewTreeObserver.OnDrawListener {
                topOf(row)?.let(drawn::add)
                if (!touched && between(drawn + 0f).isNotEmpty()) {
                    touched = true
                    content.post { dispatch(MotionEvent.ACTION_DOWN, 0f) }
                    content.postDelayed({
                        underFinger = topOf(row)
                        dispatch(MotionEvent.ACTION_CANCEL, 0f)
                    }, RESTED_MS)
                }
            }
            instrumentation.runOnMainSync {
                topOf(row)?.let(drawn::add)
                content.viewTreeObserver.addOnDrawListener(onDraw)
                change()
            }
            SystemClock.sleep(SETTLED_MS)
            instrumentation.runOnMainSync { content.viewTreeObserver.removeOnDrawListener(onDraw) }
            return drawn
        }

        /** Compose lists rows out of sight too, with nothing left of them. */
        fun shows(text: String): Boolean {
            var shown = false
            instrumentation.runOnMainSync { shown = (nodeOf(text)?.boundsInWindow?.height ?: 0f) > 0f }
            return shown
        }

        fun topNow(text: String): Float? {
            var top: Float? = null
            instrumentation.runOnMainSync { top = topOf(text) }
            return top
        }

        fun touch(action: Int, movedDown: Float) = instrumentation.runOnMainSync { dispatch(action, movedDown) }

        private fun dispatch(action: Int, movedDown: Float) {
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) downAt = now
            val event = MotionEvent.obtain(downAt, now, action, content.width / 2f, content.height / 2f + movedDown, 0)
            content.dispatchTouchEvent(event)
            event.recycle()
        }

        private fun topOf(text: String): Float? = nodeOf(text)?.positionInRoot?.y

        private fun nodeOf(text: String): SemanticsNode? = content.composeRoot()?.semanticsOwner
            ?.getAllSemanticsNodes(mergingEnabled = false)
            ?.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(text) } == true }

        private fun View.composeRoot(): RootForTest? = when (this) {
            is RootForTest -> this
            is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
            else -> null
        }
    }

    private fun message(number: Int): ChatItem {
        val text = "message $number."
        return ChatItem(
            id = "id-$number",
            channel = "channel",
            kind = MessageKind.Chat,
            timestamp = 1_790_000_000_000L + number * 1_000L,
            login = "chatter",
            displayName = "Chatter",
            text = text,
            body = MessageBody.of(listOf(Segment.Text(text)), emptyList()),
        )
    }

    private companion object {
        const val FILLED = 60
        const val MORE_THAN_A_SCREEN = 60
        const val SETTLED_MS = 1_500L
        const val RESTED_MS = 300L
        const val CLOSED_MS = 12_000L
    }
}
