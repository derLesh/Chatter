package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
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

/**
 * What a chat that slides in draws from its first frame on: the newest messages at the bottom, then the older ones
 * above them, and none ever moves. One that opens further up is there at once.
 */
@RunWith(AndroidJUnit4::class)
class OpeningChatTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = MutableStateFlow(List(FILLED) { message(it) })
    private var chatShown by mutableStateOf(false)
    private var slidingIn by mutableStateOf(true)
    private var place: ReadingPlace? = null
    private var readMark: ReadMark? = null
    private var jumpTo by mutableStateOf<String?>(null)
    private var found: Boolean? = null
    private lateinit var activity: MainActivity
    private val content get() = activity.findViewById<View>(android.R.id.content)

    @Before
    fun openTheWindow() {
        // The login screen moves all the time, and a test waits for the screen to come to rest.
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<ChatterApp>()
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
        }
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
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
        instrumentation.runOnMainSync { activity.finish() }
        // The benchmark runner brings back its own activity before the next test, and waits 45
        // seconds for nothing while this one is still closing.
        val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
        while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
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
        val frames = framesWhile { messages.value = List(FILLED) { message(it) } }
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
        messages.value = List(3) { message(it) }
        val frames = framesWhile { chatShown = true }
        assertEquals(setOf(0, 1, 2), frames.first().keys)
        assertEquals(1, frames.distinct().size)
    }

    @Test
    fun aMessageTallerThanTheScreenFillsItAtOnce() {
        messages.value += message(FILLED, "tall ".repeat(3_000))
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
        assertTrue(activity.getString(R.string.unseen_line) in onMain { texts() }.map { it.first })
        assertFalse(chipShown)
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

    private fun <T : Any> onMain(read: () -> T): T {
        lateinit var result: T
        instrumentation.runOnMainSync { result = read() }
        return result
    }

    private fun texts(): List<Pair<String, Float>> = content.composeRoot()?.semanticsOwner
        ?.getAllSemanticsNodes(mergingEnabled = false).orEmpty()
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text to node.positionInRoot.y } }

    private fun View.composeRoot(): RootForTest? = when (this) {
        is RootForTest -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
        else -> null
    }

    private fun message(number: Int, more: String = ""): ChatItem {
        val text = "message $number. $more"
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
        const val FILLED = 150
        const val READ_AT = 60
        const val SETTLED_MS = 1_500L
        const val CLOSED_MS = 12_000L
        val NUMBER = Regex("message (\\d+)\\.")
    }
}
