package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * After a jump to one of the newest messages the new ones carry it up to the middle, and there it
 * stays until the user scrolls. On the way it never leaves the screen and never moves back down.
 */
@RunWith(AndroidJUnit4::class)
class JumpedMessageTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val messages = MutableStateFlow(emptyList<ChatItem>())
    private var target = 0
    private var place: ReadingPlace? = null
    private var chatNumber by mutableIntStateOf(0)
    private var chatShown by mutableStateOf(true)
    private var jumpTo by mutableStateOf<String?>(null)
    private var smooth by mutableStateOf(false)
    /** What the keyboard takes away. */
    private var takenBelow by mutableStateOf(0.dp)
    private lateinit var activity: MainActivity

    @Before
    fun openTheWindow() {
        Configurator.getInstance().waitForIdleTimeout = 0
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val imageLoader = ImageLoader(activity)
        instrumentation.runOnMainSync {
            activity.setContent {
                ChatterTheme {
                    // A chat of its own for each jump.
                    if (chatShown) key(chatNumber) {
                        ChatList(
                            messages = messages,
                            style = rememberChatStyle(Settings(), emptyMap()),
                            imageLoader = imageLoader,
                            onGesture = { _, _ -> },
                            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = takenBelow),
                            smoothScrolling = smooth,
                            place = place,
                            onLeave = { place = it },
                            jumpTo = jumpTo,
                            onJumped = { jumpTo = null },
                        )
                    }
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
    fun newMessagesCarryItToTheMiddleAndNoFurther() = withAndWithoutSmoothScrolling {
        for (below in listOf(0, 3)) {
            open(newer = below)
            assertFalse("Offers a way to where it is", device.hasObject(toNewest))
            watch {
                assertRises { arriveOneByOne(MORE_THAN_A_SCREEN) }
                assertInTheMiddle()
                assertStays {
                    arriveOneByOne(5)
                    messages.value = messages.value.drop(150)
                }
            }
            device.findObject(toNewest).click()
            assertFollows()
        }
    }

    @Test
    fun manyMessagesAtOnceLeaveItInTheMiddleAndCountWhatIsBelow() = withAndWithoutSmoothScrolling {
        open(newer = 1)
        watch {
            assertRises { arrive(300) }
            assertInTheMiddle()
        }
        assertCounts(onMain { messages.value.last().id.toInt() - bottomRow() })
        device.findObject(toNewest).click()
        assertFollows()
    }

    @Test
    fun aMessageTallerThanHalfTheScreenIsReadableInFull() = withAndWithoutSmoothScrolling {
        open(newer = 1, lines = tallLines())
        watch {
            assertRises { arriveOneByOne(MORE_THAN_A_SCREEN) }
            assertInTheMiddle()
        }
    }

    @Test
    fun inAChatShorterThanTheScreenItIsNeverLost() = withAndWithoutSmoothScrolling {
        for (step in listOf(1, 60)) {
            open(older = 4, newer = 2)
            watch { assertRises { repeat(60 / step) { arrive(step); SystemClock.sleep(50) } } }
            assertTrue("Offers no way back", waitFor { device.hasObject(toNewest) })
            device.findObject(toNewest).click()
            assertFollows()
        }
    }

    @Test
    fun scrollingOnTheWayDecidesAsAnywhereElse() = withAndWithoutSmoothScrolling {
        open(newer = 1)
        arriveOneByOne(2)
        swipe(toOlder = true)
        watch { assertStays { arriveOneByOne(5) } }
        assertCounts(5)
        swipeToTheNewest()
        assertFollows()

        open(newer = 1)
        arriveOneByOne(2)
        swipe(toOlder = false)
        assertFollows()
    }

    @Test
    fun aSecondJumpTakesOver() = withAndWithoutSmoothScrolling {
        open(newer = 6)
        arriveOneByOne(2)
        jumpTo(LOADED - 1)
        watch {
            assertRises { arriveOneByOne(MORE_THAN_A_SCREEN) }
            assertInTheMiddle()
        }
    }

    @Test
    fun itIsCarriedOnAfterTheChatWasLeft() = withAndWithoutSmoothScrolling {
        for (awayFor in listOf(0, 2, 200)) for (now in listOf(0.dp, SHORTER)) {
            open(newer = 1)
            arriveOneByOne(2)
            leaveAndReturn(now) { if (awayFor > 0) arrive(awayFor) }
            watch {
                assertRises { arriveOneByOne(MORE_THAN_A_SCREEN) }
                assertInTheMiddle()
            }
        }
    }

    @Test
    fun aKeyboardOnTheWayDoesNotLoseIt() = withAndWithoutSmoothScrolling {
        open(newer = 1)
        arriveOneByOne(2)
        show { takenBelow = SHORTER }
        watch {
            assertRises { arriveOneByOne(MORE_THAN_A_SCREEN) }
            assertInTheMiddle()
        }
        show { takenBelow = 0.dp }
        watch { assertStays { arriveOneByOne(5) } }
        assertTrue("Offers no way back", device.hasObject(toNewest))
    }

    private fun withAndWithoutSmoothScrolling(test: () -> Unit) = listOf(false, true).forEach {
        show { smooth = it }
        test()
    }

    /** A chat with a jump to the message that has [newer] ones below it. */
    private fun open(newer: Int, older: Int = LOADED - 1 - newer, lines: Int = 1) {
        show {
            target = older
            place = null
            takenBelow = 0.dp
            messages.value = List(older + 1 + newer) { message(it, lines = if (it == older) lines else 1) }
            chatNumber++
            jumpTo = "$older"
        }
    }

    private fun jumpTo(number: Int) = show {
        target = number
        jumpTo = "$number"
    }

    private fun leaveAndReturn(taken: Dp, meanwhile: () -> Unit) {
        show { chatShown = false }
        meanwhile()
        show {
            takenBelow = taken
            chatShown = true
        }
    }

    private fun show(change: () -> Unit) {
        instrumentation.runOnMainSync(change)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun arrive(count: Int) = instrumentation.runOnMainSync {
        val next = messages.value.last().id.toInt() + 1
        messages.value += List(count) { message(next + it) }
    }

    private fun arriveOneByOne(count: Int) = repeat(count) {
        arrive(1)
        SystemClock.sleep(50)
    }

    /** Where the message is in every frame, while [test] runs. */
    private fun watch(test: Watch.() -> Unit) {
        val watch = Watch()
        val content = activity.findViewById<View>(android.R.id.content)
        // Right after the frame: Compose may still lay out rows while it draws.
        val afterDrawing = Handler(Looper.getMainLooper())
        val onDraw = ViewTreeObserver.OnDrawListener { afterDrawing.postAtFrontOfQueue { watch.drawn += rowOf(textOf(target)) } }
        instrumentation.runOnMainSync {
            watch.drawn += rowOf(textOf(target))
            content.viewTreeObserver.addOnDrawListener(onDraw)
        }
        try {
            watch.test()
        } finally {
            instrumentation.runOnMainSync { content.viewTreeObserver.removeOnDrawListener(onDraw) }
        }
    }

    private inner class Watch {
        val drawn = mutableListOf<Row>()

        fun assertRises(change: () -> Unit) {
            val rows = rowsWhile(change)
            assertTrue("Left the screen: $rows", rows.none { it.cutOff })
            assertTrue("Moved back down: $rows", rows.zipWithNext().all { (before, after) -> after.top <= before.top + 1 })
        }

        fun assertStays(change: () -> Unit) {
            val rows = rowsWhile(change)
            assertTrue("Moved: $rows", rows.all { abs(it.top - rows.first().top) <= 1 })
        }

        fun assertInTheMiddle() {
            val row = onMain { rowOf(textOf(target)) }
            val list = device.findObject(By.res(CHAT_LIST_TAG)).visibleBounds
            assertEquals("Middle of $row in $list", list.exactCenterY(), (row.top + row.bottom) / 2, ALMOST)
        }

        private fun rowsWhile(change: () -> Unit): List<Row> {
            val from = onMain { drawn.lastIndex }
            change()
            SystemClock.sleep(SETTLED_MS)
            return onMain { drawn.drop(from) }
        }
    }

    private data class Row(val top: Float, val bottom: Float, val cutOff: Boolean)

    private fun rowOf(text: String): Row {
        val node = nodes().firstOrNull { it.texts().any { shown -> text in shown } } ?: return Row(0f, 0f, cutOff = true)
        val top = node.positionInWindow.y
        return Row(top, top + node.size.height, cutOff = node.boundsInWindow.height < node.size.height - 1)
    }

    /** The number of the lowest message on screen. */
    private fun bottomRow(): Int = nodes()
        .filter { it.boundsInWindow.height > 0 }
        .flatMap { it.texts() }
        .mapNotNull { Regex("message (\\d+)\\.").find(it)?.groupValues?.get(1)?.toInt() }
        .max()

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun nodes(): List<SemanticsNode> = activity.findViewById<View>(android.R.id.content).composeRoot()
        ?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty()

    private fun View.composeRoot(): RootForTest? = when (this) {
        is RootForTest -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
        else -> null
    }

    private fun assertFollows() {
        SystemClock.sleep(SETTLED_MS)
        arriveOneByOne(MORE_THAN_A_SCREEN)
        SystemClock.sleep(SETTLED_MS)
        assertEquals("The newest on screen", messages.value.last().id.toInt(), onMain(::bottomRow))
        assertTrue("Still offers the way back", waitFor { !device.hasObject(toNewest) })
    }

    private fun assertCounts(expected: Int) {
        val label = activity.resources.getQuantityString(R.plurals.new_messages_count, expected, expected.toString())
        // A screen reader gets a change of the number only every ten seconds.
        val said = waitFor(12_000) { device.hasObject(By.desc(label)) }
        assertTrue("$label, but the button says ${device.findObject(toNewest)?.children?.map { it.contentDescription }}", said)
    }

    /** By its class, as its text is not in the accessibility tree. */
    private val toNewest get() = By.pkg(activity.packageName).clazz("android.widget.Button")

    private fun swipeToTheNewest() {
        waitFor(15_000) {
            swipe(toOlder = false)
            !device.hasObject(toNewest)
        }
    }

    private fun swipe(toOlder: Boolean) {
        val x = device.displayWidth / 2
        val high = device.displayHeight * 4 / 10
        val low = device.displayHeight * 5 / 10
        if (toOlder) device.swipe(x, high, x, low, 12) else device.swipe(x, low, x, high, 12)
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

    private fun <T : Any> onMain(read: () -> T): T {
        lateinit var result: T
        instrumentation.runOnMainSync { result = read() }
        return result
    }

    /** As many lines as fill about two thirds of the chat. */
    private fun tallLines(): Int = activity.resources.displayMetrics.run { (heightPixels / density / 20 * 0.6f).toInt() }

    private fun textOf(number: Int) = "message $number."

    private fun message(number: Int, lines: Int = 1): ChatItem {
        val text = textOf(number) + "\nand on".repeat(lines - 1)
        return ChatItem(
            id = "$number",
            channel = "channel",
            kind = MessageKind.Chat,
            timestamp = number.toLong(),
            login = "chatter",
            displayName = "Chatter",
            text = text,
            body = MessageBody.of(listOf(Segment.Text(text))),
        )
    }

    private companion object {
        const val LOADED = 400
        const val MORE_THAN_A_SCREEN = 60
        val SHORTER = 300.dp
        const val SETTLED_MS = 800L
        const val TIMEOUT_MS = 5_000L
        const val CLOSED_MS = 12_000L
        /** Pixels: the rounding of half a room, and the gap at the top edge of the list. */
        const val ALMOST = 8f
    }
}
