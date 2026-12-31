package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.MissedMentions
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The button for missed mentions counts what was never on screen and goes through it, the oldest
 * first, and each tap lands on it again without moving the finger. The one for messages AutoMod
 * holds above it leads to them until they are decided.
 */
@RunWith(AndroidJUnit4::class)
class MissedMentionsButtonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val scope = CoroutineScope(Dispatchers.Default)
    private var missed = MissedMentions(MutableStateFlow(null), scope)
    private val messages = MutableStateFlow(List(LOADED) { message(it) })
    private lateinit var activity: MainActivity
    private var pinned by mutableStateOf(0.dp)
    private var leftAt: ReadingPlace? = null

    private fun message(number: Int, mention: Boolean = false): ChatItem {
        val text = if (mention) "@you mention $number." else "message $number."
        return ChatItem(
            id = "$number", channel = "channel", kind = MessageKind.Chat, timestamp = number.toLong(), login = "chatter",
            displayName = "Chatter", text = text, body = MessageBody.of(listOf(Segment.Text(text))), isMention = mention,
        )
    }

    @Before
    fun openTheWindow() {
        Configurator.getInstance().waitForIdleTimeout = 0
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
    }

    @After
    fun closeTheWindow() {
        scope.cancel()
        instrumentation.runOnMainSync { activity.finish() }
        // The benchmark runner brings back its own activity before the next test, and waits 45
        // seconds for nothing while this one is still closing.
        waitFor { activity.isDestroyed }
    }

    @Test
    fun eachTapGoesToTheNextOne() {
        miss(100, 200, 300)
        show()
        assertCount(3)
        val place = device.findObject(By.desc(label(3))).visibleCenter
        listOf(100 to 2, 200 to 1, 300 to 0).forEach { (mention, left) ->
            device.click(place.x, place.y)
            assertOnScreen("@you mention $mention.")
            assertCount(left)
        }
    }

    /** With less than a screen of messages above it, a mention cannot get down to the input first. */
    @Test
    fun theOldestMessagesOfAShortChatAreReached() {
        listOf(false, true).forEach { smooth ->
            missed = MissedMentions(MutableStateFlow(null), scope)
            messages.value = List(SHORT) { message(it) }
            miss(1, 6)
            show(smoothScrolling = smooth)
            assertCount(2)
            device.findObject(By.desc(label(2))).click()
            assertOnScreen("@you mention 1.")
            assertCount(0)
        }
    }

    @Test
    fun theLineAboveTheNewMessagesIsReachedInAShortChat() {
        messages.value = List(SHORT) { message(it) }
        show(readMark = ReadMark("5", 5))
        val chip = activity.resources.getQuantityString(R.plurals.unseen_messages, SHORT - 6, SHORT - 6)
        device.findObject(By.text(chip)).click()
        assertOnScreen(activity.getString(R.string.unseen_line))
    }

    @Test
    fun theFirstNewMessageIsReachedBelowAPinnedMessage() {
        show(readMark = ReadMark("300", 300), pinned = 150.dp)
        val density = activity.resources.displayMetrics.density
        val belowThePin = device.findObject(By.res(CHAT_LIST_TAG)).visibleBounds.top + 150 * density
        val chip = device.findObject(By.text(activity.resources.getQuantityString(R.plurals.unseen_messages, LOADED - 301, LOADED - 301)))
        assertTrue("The chip is at ${chip.visibleBounds}", chip.visibleBounds.top >= belowThePin)
        chip.click()
        assertOnScreen("message 301.")
        SystemClock.sleep(SETTLED_MS)
        val reached = device.findObject(By.textContains("message 301.")).visibleBounds
        assertTrue("The first new message is at $reached", reached.top >= belowThePin)
    }

    /** With the keyboard open and the phone on its side, little of the chat is left above the input. */
    @Test
    fun eachTapGoesToTheNextOneInLittleRoomWithLargeText() {
        miss(100, 200, 300)
        show(fontScale = 2f, covered = screenHeight() - 260.dp)
        assertCount(3)
        listOf(100 to 2, 200 to 1, 300 to 0).forEach { (mention, left) ->
            device.findObject(By.desc(label(left + 1))).click()
            assertOnScreen("@you mention $mention.")
            assertCount(left)
        }
    }

    @Test
    fun oneThatArrivesAtTheNewestMessageIsSeen() {
        show()
        arrive(message(LOADED, mention = true))
        assertOnScreen("@you mention $LOADED.")
        repeat(20) {
            assertCount(0)
            SystemClock.sleep(50)
        }
    }

    @Test
    fun oneThatArrivesFurtherDownIsMissedUntilItIsScrolledTo() {
        show()
        repeat(3) { swipe(toOlder = true) }
        arrive(message(LOADED, mention = true))
        assertCount(1)
        assertTrue(
            "Never scrolled to it",
            waitFor {
                swipe(toOlder = false)
                device.hasObject(By.textContains("@you mention $LOADED."))
            },
        )
        // It may show no more than its edge yet, and counts as seen from its middle on.
        swipe(toOlder = false)
        assertCount(0)
    }

    @Test
    fun oneTrimmedAwayLeavesTheCount() {
        miss(100, 300)
        show()
        assertCount(2)
        messages.value = messages.value.drop(150)
        assertCount(1)
    }

    @Test
    fun oneBehindTheInputIsNotSeen() {
        miss(LOADED - 1)
        val before = messages.value[LOADED - 2]
        show(covered = 200.dp, place = ReadingPlace(before.listKey, before.timestamp, offset = 0, newestWhenLeft = null))
        assertOnScreen("message ${LOADED - 2}.")
        assertCount(1)
        device.findObject(By.desc(label(1))).click()
        assertCount(0)
    }

    @Test
    fun oneBehindAPinnedMessageIsNotSeen() {
        miss(LOADED - 12)
        show(pinned = screenHeight() - 200.dp)
        assertOnScreen("@you mention ${LOADED - 12}.")
        assertCount(1)
        device.findObject(By.desc(label(1))).click()
        assertCount(0)
        assertBelowThePin("@you mention ${LOADED - 12}.")
    }

    @Test
    fun theOldestMessageIsReachedBelowAPinnedMessage() {
        listOf(false, true).forEach { smooth ->
            missed = MissedMentions(MutableStateFlow(null), scope)
            messages.value = List(LOADED) { message(it) }
            miss(0)
            show(pinned = 150.dp, smoothScrolling = smooth)
            assertCount(1)
            device.findObject(By.desc(label(1))).click()
            assertBelowThePin("@you mention 0.")
            assertCount(0)
        }
    }

    @Test
    fun theOldestHeldMessageIsReachedBelowAPinnedMessage() {
        messages.value = listOf(held(0)) + messages.value.drop(1)
        show(pinned = 150.dp)
        assertHeldCount(1)
        device.findObject(By.desc(heldLabel(1))).click()
        assertBelowThePin("held 0.")
        assertHeldCount(0)
        swipe(toOlder = true)
        assertBelowThePin("held 0.")

        // Unfolded, it covers the held message.
        pinned = 350.dp
        assertHeldCount(1)
        device.findObject(By.desc(heldLabel(1))).click()
        assertBelowThePin("held 0.")
        assertHeldCount(0)
    }

    @Test
    fun theOldestMessageIsStillBelowThePinnedMessageInTheTabThatWasLeft() {
        miss(0)
        show(pinned = 150.dp)
        assertCount(1)
        device.findObject(By.desc(label(1))).click()
        assertBelowThePin("@you mention 0.")
        val before = bounds("@you mention 0.")
        missed = MissedMentions(MutableStateFlow(null), scope)
        show(pinned = 150.dp)
        val left = checkNotNull(leftAt)
        missed = MissedMentions(MutableStateFlow(null), scope)
        show(pinned = 150.dp, place = left)
        assertEquals(before, bounds("@you mention 0."))
    }

    @Test
    fun noRowMovesWhenAPinnedMessageComesUnfoldsAndGoes() {
        listOf(false, true).forEach { smooth ->
            missed = MissedMentions(MutableStateFlow(null), scope)
            messages.value = List(LOADED) { message(it) }
            show(smoothScrolling = smooth)
            assertStandsStill("message ${LOADED - 3}.")
            messages.value += message(LOADED)
            assertOnScreen("message $LOADED.")

            swipe(toOlder = true)
            swipe(toOlder = true)
            assertStandsStill(lowestMessage())

            miss(0)
            pinned = 150.dp
            assertCount(1)
            device.findObject(By.desc(label(1))).click()
            assertBelowThePin("@you mention 0.")
            SystemClock.sleep(SETTLED_MS)
            assertStandsStill("message 3.")
        }
    }

    /** All of its messages fit on the screen, but not below the pinned one. */
    @Test
    fun aChatShorterThanTheScreenFollowsBehindAPinnedMessage() {
        listOf(false, true).forEach { smooth ->
            missed = MissedMentions(MutableStateFlow(null), scope)
            messages.value = List(10) { message(it) }
            show(smoothScrolling = smooth)
            assertStandsStill("message 9.")
            pinned = screenHeight() - 150.dp
            (10 until SHORT).forEach {
                messages.value += message(it)
                assertOnScreen("message $it.")
            }
        }
    }

    @Test
    fun aHeldMessageOnTopOfABusyChatStaysOnScreenUntilItIsDecided() {
        messages.value = listOf(held(0), held(1)) + messages.value.drop(2)
        show()
        assertHeldCount(2)
        device.findObject(By.desc(heldLabel(2))).click()
        assertOnScreen("held 0.")
        assertOnScreen("held 1.")
        assertHeldCount(0)
        repeat(5 * LOADED) {
            messages.value = messages.value.take(2) + messages.value.drop(3) + message(LOADED + it)
            if (it % 10 == 0) SystemClock.sleep(50)
        }
        assertOnScreen("held 0.")
        assertOnScreen("held 1.")
        assertOnScreen(activity.getString(R.string.automod_allow))

        messages.value = messages.value.drop(3) + message(6 * LOADED)
        assertTrue("Decided and still there", waitFor { !device.hasObject(By.textContains("held ")) })
        assertHeldCount(0)
    }

    @Test
    fun heldMessagesAndMissedMentionsAreReachedSideBySide() {
        miss(100)
        messages.value = messages.value.map { if (it.id == "200" || it.id == "300") held(it.id.toInt()) else it }
        show()
        assertCount(1)
        listOf(200, 300, 200).forEach {
            waitFor { device.hasObject(By.descContains("AutoMod")) }
            device.findObject(By.descContains("AutoMod")).click()
            assertOnScreen("held $it.")
            assertHeldCount(1)
        }
        assertCount(1)
        device.findObject(By.desc(label(1))).click()
        assertOnScreen("@you mention 100.")
        assertHeldCount(2)
    }

    private fun screenHeight() = activity.resources.displayMetrics.run { heightPixels / density }.dp

    private fun bounds(text: String) = device.findObject(By.textContains(text))?.visibleBounds

    private fun assertBelowThePin(text: String) {
        val edge = device.findObject(By.res(CHAT_LIST_TAG)).visibleBounds.top + (pinned.value * activity.resources.displayMetrics.density).toInt()
        waitFor { (bounds(text)?.top ?: 0) >= edge }
        val at = bounds(text)
        assertTrue("$text is at $at, and the pinned message ends at $edge", at != null && at.top >= edge)
    }

    private fun lowestMessage(): String =
        device.findObjects(By.textContains("message ")).maxBy { it.visibleBounds.top }.text.let { "message " + it.substringAfter("message ") }

    private fun assertStandsStill(text: String) {
        val before = checkNotNull(bounds(text)) { "Not on screen: $text" }
        listOf(0, 60, 150, 250, 350, 200, 150, 100, 0).forEach {
            pinned = it.dp
            SystemClock.sleep(100)
            assertEquals("Under $it dp", before, bounds(text))
        }
    }

    private fun held(number: Int) = message(number).copy(
        text = "held $number.",
        body = MessageBody.of(listOf(Segment.Text("held $number."))),
        autoMod = AutoModHold("$number", HoldReason.BlockedTerm, owner = "me"),
    )

    private fun miss(vararg numbers: Int) {
        messages.value = messages.value.map { if (it.id.toInt() in numbers) message(it.id.toInt(), mention = true) else it }
        missed.add(numbers.map { "$it" }, null)
    }

    private fun arrive(item: ChatItem) {
        missed.add(listOf(item.mentionKey), null)
        messages.value += item
    }

    private fun show(
        fontScale: Float = 1f,
        pinned: Dp = 0.dp,
        covered: Dp = 0.dp,
        place: ReadingPlace? = null,
        smoothScrolling: Boolean = false,
        readMark: ReadMark? = null,
    ) {
        val imageLoader = ImageLoader(activity)
        val missed = missed
        this.pinned = pinned
        instrumentation.runOnMainSync {
            activity.setContent {
                // A chat of its own each time.
                key(missed) {
                    val keys by missed.keys.collectAsState()
                    ChatterTheme {
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                            ChatList(
                                messages = messages,
                                topInset = { this@MissedMentionsButtonTest.pinned },
                                style = rememberChatStyle(Settings(), emptyMap()),
                                imageLoader = imageLoader,
                                onGesture = { _, _ -> },
                                // Without it the bottom of the chat and the button are behind the navigation bar.
                                modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                                missedMentions = keys,
                                onMentionsSeen = missed::onSeen,
                                place = place,
                                onLeave = { leftAt = it },
                                smoothScrolling = smoothScrolling,
                                readMark = readMark,
                                bottomInset = { covered },
                            )
                        }
                    }
                }
            }
        }
        SystemClock.sleep(SETTLED_MS)
    }

    private fun swipe(toOlder: Boolean) {
        val x = device.displayWidth / 2
        val high = device.displayHeight * 3 / 10
        val low = device.displayHeight * 7 / 10
        if (toOlder) device.swipe(x, high, x, low, 12) else device.swipe(x, low, x, high, 12)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun label(count: Int) = activity.resources.getQuantityString(R.plurals.missed_mentions_open, count, "$count")

    private fun heldLabel(count: Int) = activity.resources.getQuantityString(R.plurals.held_messages_open, count, "$count")

    private fun assertCount(expected: Int) = assertCount(expected, ::label)

    private fun assertHeldCount(expected: Int) = assertCount(expected, ::heldLabel)

    private fun assertCount(expected: Int, label: (Int) -> String) {
        fun shown() = (1..5).firstOrNull { device.hasObject(By.desc(label(it))) } ?: 0
        waitFor { shown() == expected }
        assertEquals(expected, shown())
    }

    private fun assertOnScreen(text: String) = assertTrue("Not on screen: $text", waitFor { device.hasObject(By.textContains(text)) })

    private fun waitFor(condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private companion object {
        const val LOADED = 400
        /** A little more than fits on the screen. */
        const val SHORT = 50
        const val SETTLED_MS = 800L
        const val TIMEOUT_MS = 5_000L
    }
}
