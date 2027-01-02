package me.lesh.chatter.ui.chat

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.closeWindow
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.openWindow
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.semanticsNodes
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a chat that slides in draws from its first frame on: the newest messages at the bottom, then the older ones
 * above them, and none ever moves. One that opens further up is there at once.
 */
@RunWith(AndroidJUnit4::class)
class OpeningChatTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { chatMessage(it) })
    private var chatShown by mutableStateOf(false)
    private var slidingIn by mutableStateOf(true)
    private var place: ReadingPlace? = null
    private var readMark: ReadMark? = null
    private var lineFoundFor: ReadMark? = null
    private var jumpTo by mutableStateOf<String?>(null)
    private var found: Boolean? = null
    private lateinit var activity: MainActivity
    private val content get() = activity.findViewById<View>(android.R.id.content)

    @Before
    fun openTheWindow() {
        activity = openWindow()
        val imageLoader = ImageLoader(activity)
        instrumentation.runOnMainSync {
            activity.setContent {
                ChatterTheme {
                    if (chatShown) ChatList(
                        messages = messages,
                        style = rememberChatStyle(Settings(), emptyMap()),
                        imageLoader = imageLoader,
                        onGesture = { _, _ -> },
                        modifier = Modifier.fillMaxSize(),
                        smoothScrolling = true,
                        slidingIn = { slidingIn },
                        readMark = readMark,
                        lineFoundFor = lineFoundFor,
                        onLineFound = { lineFoundFor = it },
                        place = place,
                        jumpTo = jumpTo,
                        onJumped = {
                            found = it
                            jumpTo = null
                        },
                    )
                }
            }
        }
        SystemClock.sleep(SETTLED_MS)
    }

    @After
    fun closeTheWindow() {
        activity.closeWindow()
    }

    @Test
    fun theRowsComeFromTheNewestUpAndStayWhereTheyAre() {
        val frames = framesWhile { chatShown = true }
        assertTrue("All in one frame: ${frames.first().keys}", frames.first().size < frames.last().size)
        assertFillsUpInPlace(frames)
    }

    @Test
    fun messagesThatComeAfterTheChatOpenedFillItTheSameWay() {
        messages.value = emptyList()
        framesWhile { chatShown = true }
        val frames = framesWhile { messages.value = List(FILLED) { chatMessage(it) } }
        assertTrue("All in one frame: ${frames.first().keys}", frames.first().size < frames.last().size)
        assertFillsUpInPlace(frames)
    }

    @Test
    fun aChatThatDoesNotSlideInIsThereAtOnce() {
        slidingIn = false
        val frames = framesWhile { chatShown = true }
        assertEquals(1, frames.distinct().size)
    }

    @Test
    fun aChatShorterThanTheScreenIsThereAtOnce() {
        messages.value = List(3) { chatMessage(it) }
        val frames = framesWhile { chatShown = true }
        assertEquals(setOf(0, 1, 2), frames.first().keys)
        assertEquals(1, frames.distinct().size)
    }

    @Test
    fun aMessageTallerThanTheScreenFillsItAtOnce() {
        messages.value += chatMessage(FILLED, "message $FILLED. " + "tall ".repeat(3_000))
        val frames = framesWhile { chatShown = true }
        assertEquals(setOf(FILLED), frames.last().keys)
        assertEquals(1, frames.distinct().size)
    }

    @Test
    fun aPlaceFurtherUpIsThereInTheFirstFrame() {
        val at = messages.value[READ_AT]
        place = ReadingPlace(at.listKey, at.timestamp, offset = 0, newestWhenLeft = messages.value.last().timestamp)
        val frames = framesWhile { chatShown = true }
        // The last row reaches behind the bottom edge by the list's padding.
        assertTrue("${frames.first().keys}", frames.first().keys.max() in READ_AT..READ_AT + 1)
        assertEquals(frames.last(), frames.first())
    }

    @Test
    fun aJumpWhileTheChatOpensGetsThere() {
        jumpTo = messages.value[READ_AT].id
        val frames = framesWhile { chatShown = true }
        assertEquals(true, found)
        val top = checkNotNull(frames.last()[READ_AT]) { "Not on screen: ${frames.last().keys}" }
        assertTrue("$top", top in content.height * 0.3f..content.height * 0.6f)
    }

    @Test
    fun theChipStaysAwayWhenTheLineIsAboutToShow() {
        readMark = messages.value[FILLED - 10].let { ReadMark(it.id, it.timestamp) }
        val chip = activity.resources.getQuantityString(R.plurals.unseen_messages, 9, 9)
        var chipShown = false
        framesWhile(onDraw = { chipShown = chipShown || chip in texts().map { it.first } }) { chatShown = true }
        assertTrue(activity.getString(R.string.unseen_line) in textsOnScreen())
        assertFalse(chipShown)
    }

    /** As behind the settings or while the phone turns. */
    @Test
    fun theChipStaysAwayOnceItWasUsedWhenTheChatComesBack() {
        readMark = messages.value[READ_AT].let { ReadMark(it.id, it.timestamp) }
        val newer = FILLED - 1 - READ_AT
        val chip = activity.resources.getQuantityString(R.plurals.unseen_messages, newer, newer)
        val line = activity.getString(R.string.unseen_line)
        framesWhile { chatShown = true }
        buttons().first { it.said == chip }.click()
        assertTrue("Not at the line", line in textsOnScreen())
        framesWhile { chatShown = false }
        framesWhile { chatShown = true }
        assertFalse("The line is on screen, so no chip is needed", line in textsOnScreen())
        assertFalse("The chip is back", chip in textsOnScreen())
    }

    private fun assertFillsUpInPlace(frames: List<Map<Int, Float>>) {
        val last = frames.last()
        assertTrue("Room left at the top: $last", last.values.min() < content.height * 0.1f)
        frames.forEachIndexed { number, rows ->
            val newest = FILLED - 1
            assertEquals("A gap in frame $number", (newest downTo newest - rows.size + 1).toList(), rows.keys.sortedDescending())
            rows.forEach { (message, top) -> assertEquals("Message $message in frame $number", last.getValue(message), top) }
        }
    }

    /** The top of each message on screen, by its number, in every frame with messages during and after [change]. */
    private fun framesWhile(onDraw: () -> Unit = {}, change: () -> Unit): List<Map<Int, Float>> {
        val frames = mutableListOf<Map<Int, Float>>()
        val listener = ViewTreeObserver.OnDrawListener {
            onDraw()
            val rows = texts().mapNotNull { (text, top) -> NUMBER.find(text)?.let { it.groupValues[1].toInt() to top } }.toMap()
            if (rows.isNotEmpty()) frames += rows
        }
        instrumentation.runOnMainSync {
            content.viewTreeObserver.addOnDrawListener(listener)
            change()
        }
        SystemClock.sleep(SETTLED_MS)
        instrumentation.runOnMainSync { content.viewTreeObserver.removeOnDrawListener(listener) }
        return frames
    }

    private fun textsOnScreen(): List<String> = onMain { texts() }.map { it.first }

    private fun texts(): List<Pair<String, Float>> = content.semanticsNodes()
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text to node.positionInRoot.y } }

    private companion object {
        const val FILLED = 150
        const val READ_AT = 60
        const val SETTLED_MS = 1_500L
        val NUMBER = Regex("message (\\d+)\\.")
    }
}
