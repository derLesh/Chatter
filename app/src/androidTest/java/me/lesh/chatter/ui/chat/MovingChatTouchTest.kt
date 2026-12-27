package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.ViewConfiguration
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a finger does in a chat whose messages keep coming, with smooth scrolling on and off. */
@RunWith(AndroidJUnit4::class)
class MovingChatTouchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { message(it) })

    /** What the chat did, such as "Hold 57". */
    private val done = mutableListOf<String>()

    /** The login screen moves all the time, and a test waits for the screen to come to rest. */
    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aHoldGetsTheMessageUnderTheFinger() = inChat { chat ->
        val row = newest - 6
        chat.down(chat.textOf(row))
        val held = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < held + HOLD_MS + 300) {
            arrive(1, waitMs = 100)
            chat.tremble()
        }
        chat.up()
        assertEquals(listOf("Hold $row"), done)
        chat.assertFollowing()
    }

    @Test
    fun aTapGetsTheMessageUnderTheFinger() = inChat { chat ->
        val row = newest - 6
        chat.down(chat.textOf(row))
        arrive(3)
        chat.tremble()
        chat.up()
        assertEquals(listOf("Tap $row"), done)
        chat.assertFollowing()
    }

    /** The list jumps to a message only after the frame that lays it out. */
    @Test
    fun aFingerJustBeforeTheJumpGetsItsMessage() = inChat { chat ->
        val row = newest - 6
        val at = chat.textOf(row)
        chat.afterDrawing({ messages.value += List(3) { message(newest + 1 + it) } }) { chat.down(at) }
        SystemClock.sleep(SETTLED_MS)
        chat.tremble()
        chat.up()
        assertEquals(listOf("Tap $row"), done)
        chat.assertFollowing()
    }

    @Test
    fun aTapOnALinkOpensIt() = inChat { chat ->
        val row = newest - 6
        chat.down(chat.linkOf(row))
        arrive(3)
        chat.tremble()
        chat.up()
        assertEquals(listOf("Link $row"), done)
        chat.assertFollowing()
    }

    @Test
    fun theChatGoesOnAfterACancelledTouch() = inChat { chat ->
        chat.down(chat.textOf(newest - 6))
        arrive(3)
        chat.cancel()
        assertEquals(emptyList<String>(), done)
        chat.assertFollowing()
    }

    @Test
    fun theChatWaitsForTheLastOfTwoFingers() = inChat { chat ->
        val row = newest - 6
        val before = chat.textOf(row)
        chat.down(before)
        chat.down(before + Offset(200f, 0f))
        arrive(3)
        chat.up()
        arrive(3)
        assertEquals(before, chat.textOf(row))
        chat.up()
        chat.assertFollowing()
    }

    @Test
    fun aScrollThatStartsOnAMessageStaysWhereItWasLeft() = inChat { chat ->
        val row = newest - 6
        val from = chat.textOf(row)
        chat.down(from)
        arrive(3)
        repeat(10) { chat.moveBy(40f) }
        arrive(3)
        chat.up()
        val left = chat.textOf(row)
        arrive(3)
        assertEquals(left, chat.textOf(row))
        assertNull("Went back to the newest message", chat.find(newest))
    }

    @Test
    fun aFlickUpIsNotUndoneByNewMessages() = inChat { chat ->
        repeat(3) {
            chat.down(chat.textOf(newest - 6))
            repeat(4) { chat.moveBy(60f) }
            chat.up()
            // In every frame until after the fling has ended: one of them is the frame it ends in.
            repeat(90) { arrive(1, waitMs = FRAME_MS) }
            assertNull("Went back to the newest message", chat.find(newest))
            repeat(8) { chat.flingDown() }
            chat.assertFollowing()
        }
    }

    @Test
    fun aSlowDragBackToTheBottomFollowsAgain() = inChat { chat ->
        chat.scrollUp()
        chat.fingerBackDown(by = SCROLLED_UP * 1.5f) { arrive(5, waitMs = 0) }
        // The finger rests before it lifts, so nothing goes on by itself.
        arrive(3)
        chat.up()
        chat.assertFollowing()
    }

    @Test
    fun aDragThatStopsAboveTheBottomStaysThere() = inChat { chat ->
        chat.scrollUp()
        val bottom = newest
        chat.fingerBackDown(by = SCROLLED_UP * 0.9f) { arrive(5, waitMs = 0) }
        arrive(3)
        chat.up()
        val row = bottom - 6
        val left = chat.textOf(row)
        arrive(3)
        assertEquals(left, chat.textOf(row))
        assertNull("Went back to the newest message", chat.find(newest))
    }

    @Test
    fun aLongDragFurtherUpKeepsItsPlace() = inChat { chat ->
        chat.scrollUp()
        val row = newest - 20
        chat.down(chat.textOf(row))
        repeat(5) { chat.moveBy(20f) }
        val held = chat.textOf(row)
        repeat(6) { arrive(30, waitMs = 50) }
        chat.tremble()
        chat.up()
        assertEquals(held.y, chat.textOf(row).y, 2f)
    }

    private val newest get() = messages.value.last().id.toInt()

    private fun arrive(count: Int, waitMs: Long = SETTLED_MS) {
        messages.value += List(count) { message(newest + 1 + it) }
        SystemClock.sleep(waitMs)
    }

    private fun inChat(test: (Chat) -> Unit) {
        // Not an ActivityScenario: closing one takes 45 seconds here, as the activity it opens for
        // that crashes without the test library, which only the app's APK has.
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            for (smooth in listOf(false, true)) {
                done.clear()
                show(activity, smooth)
                test(Chat(activity))
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            // The benchmark runner brings back its own activity before the next test, and waits
            // 45 seconds for nothing while this one is still closing.
            val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
            while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
        }
    }

    private fun show(activity: MainActivity, smooth: Boolean) {
        val imageLoader = ImageLoader(activity)
        val links = object : UriHandler {
            override fun openUri(uri: String) {
                done += "Link ${uri.substringAfterLast('/')}"
            }
        }
        instrumentation.runOnMainSync {
            activity.setContent {
                val system = LocalViewConfiguration.current
                val touch = remember(system) {
                    object : ViewConfiguration by system {
                        override val longPressTimeoutMillis = HOLD_MS
                    }
                }
                ChatterTheme {
                    CompositionLocalProvider(LocalUriHandler provides links, LocalViewConfiguration provides touch) {
                        key(smooth) {
                            ChatList(
                                messages = messages,
                                style = rememberChatStyle(Settings(), emptyMap()),
                                imageLoader = imageLoader,
                                onGesture = { item, gesture -> done += "$gesture ${item.id}" },
                                modifier = Modifier.fillMaxSize(),
                                smoothScrolling = smooth,
                            )
                        }
                    }
                }
            }
        }
        SystemClock.sleep(SHOWN_MS)
    }

    private inner class Chat(private val activity: MainActivity) {
        private val content = activity.findViewById<View>(android.R.id.content)
        private var downAt = 0L

        /** The id and place of each finger that is down. */
        private val fingers = mutableListOf<Pair<Int, Offset>>()

        fun down(at: Offset) {
            if (fingers.isEmpty()) downAt = SystemClock.uptimeMillis()
            fingers += fingers.size to at
            send(if (fingers.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN or (fingers.lastIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
        }

        /** Runs [then] when [change] has been drawn, before anything else on the main thread. */
        fun afterDrawing(change: () -> Unit, then: () -> Unit) {
            val drawn = CountDownLatch(1)
            val listener = ViewTreeObserver.OnDrawListener {
                if (drawn.count > 0) content.handler.postAtFrontOfQueue {
                    then()
                    drawn.countDown()
                }
            }
            instrumentation.runOnMainSync {
                content.viewTreeObserver.addOnDrawListener(listener)
                change()
            }
            assertTrue("Nothing was drawn", drawn.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { content.viewTreeObserver.removeOnDrawListener(listener) }
        }

        fun moveBy(y: Float) {
            fingers[0] = fingers[0].let { (id, at) -> id to at + Offset(0f, y) }
            send(MotionEvent.ACTION_MOVE)
            SystemClock.sleep(FRAME_MS)
        }

        /** No finger is perfectly still, and only a movement has Compose look whether the row is still under it. */
        fun tremble() = moveBy(1f)

        /** Moves the chat up by [SCROLLED_UP] pixels and leaves it there. */
        fun scrollUp() {
            down(textOf(newest - 10))
            repeat(20) { moveBy(SCROLLED_UP / 20) }
            SystemClock.sleep(SETTLED_MS)
            tremble()
            up()
        }

        /** Drags the chat towards its newest message, with as many fingers in turn as it takes, and leaves the last one down. */
        fun fingerBackDown(by: Float, onMove: () -> Unit = {}) {
            var left = by
            while (true) {
                val y = content.height * 0.85f
                down(Offset(content.width * 0.5f, y))
                repeat(30) {
                    if (left <= 0) return
                    moveBy(-content.height * 0.02f)
                    left -= content.height * 0.02f
                    if (it % 5 == 0) onMove()
                }
                if (left <= 0) return
                up()
            }
        }

        fun flingDown() {
            down(Offset(content.width * 0.5f, content.height * 0.85f))
            repeat(5) { moveBy(-content.height * 0.12f) }
            up()
        }

        /** Lifts the finger that went down first. */
        fun up() {
            send(if (fingers.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP)
            fingers.removeAt(0)
            SystemClock.sleep(SETTLED_MS)
        }

        fun cancel() {
            send(MotionEvent.ACTION_CANCEL)
            fingers.clear()
            SystemClock.sleep(SETTLED_MS)
        }

        fun assertFollowing() {
            assertNotNull("Not at the newest message", find(newest))
            arrive(1)
            assertNotNull("Stopped following", find(newest))
        }

        fun textOf(message: Int): Offset = checkNotNull(find(message)) { "Message $message is not on screen" }
            .let { Offset(it.left + it.width * 0.45f, it.center.y) }

        fun linkOf(message: Int): Offset = checkNotNull(find(message)) { "Message $message is not on screen" }
            .let { Offset(it.left + it.width * 0.9f, it.center.y) }

        fun find(message: Int): Rect? {
            var found: Rect? = null
            instrumentation.runOnMainSync {
                found = content.composeRoot()?.semanticsOwner
                    ?.getAllSemanticsNodes(mergingEnabled = false)
                    ?.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(textOfMessage(message)) } == true }
                    ?.boundsInWindow
            }
            return found
        }

        private fun send(action: Int) {
            val ids = fingers.map { (id) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = fingers.map { (_, at) -> MotionEvent.PointerCoords().apply { x = at.x; y = at.y; pressure = 1f; size = 1f } }
            val event = MotionEvent.obtain(
                downAt, SystemClock.uptimeMillis(), action, fingers.size, ids.toTypedArray(), places.toTypedArray(),
                0, 0, 1f, 1f, 0, 0, 0, 0,
            )
            onMain { activity.dispatchTouchEvent(event) }
            event.recycle()
        }

        private fun onMain(run: () -> Unit) {
            if (Looper.getMainLooper().isCurrentThread) run() else instrumentation.runOnMainSync(run)
        }

        private fun View.composeRoot(): RootForTest? = when (this) {
            is RootForTest -> this
            is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
            else -> null
        }
    }

    private fun message(number: Int) = ChatItem(
        id = "$number",
        channel = "channel",
        kind = MessageKind.Chat,
        timestamp = 1_790_000_000_000L + number * 1_000L,
        login = "chatter",
        displayName = "Chatter",
        text = textOfMessage(number),
        body = MessageBody.of(
            listOf(Segment.Text("message $number, see "), Segment.Link("example.com/$number", "https://example.com/$number")),
            emptyList(),
        ),
    )

    private fun textOfMessage(number: Int) = "message $number, see "

    private companion object {
        const val FILLED = 60
        const val SHOWN_MS = 1_500L
        const val SETTLED_MS = 300L
        const val FRAME_MS = 16L
        const val SCROLLED_UP = 900f

        /** Longer than on a phone: on a slow emulator a tap would otherwise count as a hold. */
        const val HOLD_MS = 1_000L
        const val CLOSED_MS = 12_000L
    }
}
