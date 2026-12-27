package me.lesh.chatter.flows

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.ui.chat.CHAT_LIST_TAG
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_MESSAGE
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Whoever reads further up in a chat is still there after another tab, the settings, turning the
 * phone and hundreds of messages at once. Whoever is at the newest message is there again and
 * follows.
 *
 * The messages are Chatter's own lines in made-up channels, read as a guest.
 */
@RunWith(AndroidJUnit4::class)
class ReadingPlaceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val writing = CoroutineScope(Dispatchers.Default)
    private val first = Chat("chatter_test_first", "first")
    private val second = Chat("chatter_test_second", "second")

    @Before
    fun openTheChats() {
        // The chat never comes to rest, and looking for a row would wait for that.
        Configurator.getInstance().waitForIdleTimeout = 0
        device.setOrientationNatural()
        runBlocking {
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
            app.container.channels.add(first.channel)
            app.container.channels.add(second.channel)
        }
        open(Intent.FLAG_ACTIVITY_CLEAR_TASK, first)
        first.arrive(FILLED)
        second.arrive(FILLED)
        first.assertFollowing()
        writing.launch {
            while (true) {
                delay(1_000L / PER_SECOND)
                first.write()
                second.write()
            }
        }
    }

    @After
    fun closeTheChats() {
        writing.cancel()
        device.unfreezeRotation()
        val activity = activity()
        instrumentation.runOnMainSync { activity?.finish() }
        // The benchmark runner brings back its own activity before the next test, and waits 45
        // seconds for nothing while this one is still closing.
        val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
        while (activity?.isDestroyed == false && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
        runBlocking {
            app.container.channels.remove(first.channel)
            app.container.channels.remove(second.channel)
        }
    }

    @Test
    fun theSettingsKeepThePlace() = first.assertPlaceKept { openAndCloseTheSettings() }

    @Test
    fun turningThePhoneKeepsThePlace() = first.assertPlaceKept { turnThePhoneAndBack() }

    @Test
    fun manyMessagesAtOnceKeepThePlace() = first.assertPlaceKept { first.arrive(MANY) }

    @Test
    fun manyMessagesWhileAwayKeepThePlace() = first.assertPlaceKept { leaveTheAppWhile { first.arrive(MANY) } }

    @Test
    fun everyTabKeepsItsOwnPlace() = first.assertPlaceKept {
        swipeToNextTab()
        second.assertFollowing()
        second.assertPlaceKept {
            swipeToPreviousTab()
            swipeToNextTab()
        }
        swipeToPreviousTab()
    }

    @Test
    fun aSwipeShowsTheNextTabAlreadyAtItsPlace() {
        swipeToNextTab()
        second.scrollUp()
        val left = second.rows()
        swipeToPreviousTab()
        val seen = mutableListOf<Map<Int, Rect>>()
        val swipe = thread { device.swipe(device.displayWidth * 9 / 10, middle, device.displayWidth / 10, middle, 200) }
        while (swipe.isAlive) seen += second.rows()
        seen += second.rows()
        val shown = seen.filter { it.isNotEmpty() }
        assertTrue("Only seen ${shown.size} times on its way in", shown.size > 3)
        for (rows in shown) {
            val moved = rows.keys.filter { it in left }.map { abs(rows.getValue(it).top - left.getValue(it).top) }
            assertTrue("Shown at ${rows.keys} instead of ${left.keys}, moved $moved", moved.isNotEmpty() && moved.max() <= 1)
        }
    }

    @Test
    fun aMessageAskedForWinsOverThePlace() {
        first.scrollUp()
        swipeToNextTab()
        first.arrive(MANY)
        val wanted = first.newest - MANY / 2
        open(Intent.FLAG_ACTIVITY_SINGLE_TOP, first, first.idOf(wanted))
        assertTrue("Message $wanted is not on screen: ${first.rows().keys}", wanted in first.rows())
        swipeToNextTab()
        swipeToPreviousTab()
        assertTrue("Message $wanted was left again: ${first.rows().keys}", wanted in first.rows())
    }

    @Test
    fun theNewestMessageIsFollowedAgainAfterwards() {
        openAndCloseTheSettings()
        first.assertFollowing()
        turnThePhoneAndBack()
        first.assertFollowing()
        swipeToNextTab()
        swipeToPreviousTab()
        first.assertFollowing()
        first.arrive(MANY)
        first.assertFollowing()
        leaveTheAppWhile { first.arrive(MANY) }
        first.assertFollowing()
    }

    @Test
    fun aPlaceThatIsGoneGivesWayToTheNewestMessage() {
        first.scrollUp()
        leaveTheAppWhile { first.arrive(MORE_THAN_KEPT) }
        first.assertFollowing()
        first.scrollUp()
        swipeToNextTab()
        first.arrive(MORE_THAN_KEPT)
        swipeToPreviousTab()
        first.assertFollowing()
    }

    @Test
    fun theButtonCountsOnAndLeadsBack() {
        first.scrollUp()
        val left = countOnTheButton()
        swipeToNextTab()
        first.arrive(MANY)
        swipeToPreviousTab()
        val after = countOnTheButton()
        assertTrue("$left new messages, and $after after $MANY more", after in left + MANY..left + MANY + MOST_MEANWHILE)
        device.findObject(By.text(NEW_MESSAGES)).click()
        first.assertFollowing()
    }

    private val middle get() = device.displayHeight / 2

    private inner class Chat(val channel: String, private val word: String) {
        private val written = AtomicInteger()

        /** The time comes before the message. */
        private val row = Pattern.compile(".*$word [0-9]+")
        val newest get() = written.get()

        fun write() {
            app.container.chat.postNotice(channel, "$word ${written.incrementAndGet()}")
        }

        fun arrive(count: Int) {
            repeat(count) { write() }
            SystemClock.sleep(SETTLED_MS)
        }

        fun idOf(message: Int): String = runBlocking {
            app.container.chat.shownIn(channel).first { it.text == "$word $message" }.id
        }

        /** The messages on screen, by number. */
        fun rows(): Map<Int, Rect> {
            repeat(5) {
                try {
                    return device.findObjects(By.text(row)).associate {
                        it.text.substringAfterLast(' ').toInt() to it.visibleBounds
                    }
                } catch (_: StaleObjectException) {
                    // A row went off screen between finding and reading it.
                }
            }
            error("The rows never stood still")
        }

        fun scrollUp() {
            val x = device.displayWidth / 2
            repeat(3) { device.swipe(x, device.displayHeight * 3 / 10, x, device.displayHeight * 7 / 10, 12) }
            SystemClock.sleep(SETTLED_MS)
            assertNull("Did not scroll up", newestOnScreen())
        }

        fun assertPlaceKept(meanwhile: () -> Unit) {
            scrollUp()
            val (row, place) = rows().minBy { abs(it.value.centerY() - middle) }
            meanwhile()
            val rows = rows()
            assertTrue("Message $row is gone, on screen are ${rows.keys}", row in rows)
            val moved = abs(rows.getValue(row).top - place.top)
            assertTrue("Message $row moved by $moved px", moved <= place.height())
            assertNull("At the newest message", newestOnScreen())
        }

        fun assertFollowing() = repeat(2) {
            val before = newest
            assertTrue("$before is not on screen: ${rows().keys}", waitFor { rows().keys.any { it >= before } })
            arrive(1)
        }

        /** One of the last second's messages; the list may be that far behind. */
        private fun newestOnScreen() = rows().keys.firstOrNull { it > newest - PER_SECOND }
    }

    private fun open(flag: Int, chat: Chat, message: String? = null) {
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flag)
                .putExtra(EXTRA_CHANNEL, chat.channel).putExtra(EXTRA_MESSAGE, message),
        )
        chatIsBack()
    }

    private fun swipeToNextTab() = swipe(from = device.displayWidth * 9 / 10, to = device.displayWidth / 10)

    private fun swipeToPreviousTab() = swipe(from = device.displayWidth / 10, to = device.displayWidth * 9 / 10)

    private fun swipe(from: Int, to: Int) {
        device.swipe(from, middle, to, middle, 10)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun openAndCloseTheSettings() {
        val settings = device.wait(Until.findObject(By.desc(app.getString(R.string.settings))), TIMEOUT_MS)
        assertNotNull("No button for the settings", settings)
        settings.click()
        assertTrue(device.wait(Until.hasObject(By.text(app.getString(R.string.settings_appearance))), TIMEOUT_MS))
        // The chat only loses its state once it is gone from the screen.
        assertTrue(device.wait(Until.gone(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
        SystemClock.sleep(SETTLED_MS)
        device.pressBack()
        chatIsBack()
    }

    private fun turnThePhoneAndBack() {
        val upright = activity()
        device.setOrientationLeft()
        assertTrue("The phone did not turn", waitFor { activity().let { it != null && it !== upright } })
        chatIsBack()
        val turned = activity()
        device.setOrientationNatural()
        assertTrue("The phone did not turn back", waitFor { activity().let { it != null && it !== turned } })
        chatIsBack()
    }

    private fun leaveTheAppWhile(meanwhile: () -> Unit) {
        device.pressHome()
        assertTrue(waitFor { activity() == null })
        meanwhile()
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        chatIsBack()
    }

    private fun chatIsBack() {
        assertTrue(device.wait(Until.hasObject(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
        SystemClock.sleep(SETTLED_MS)
    }

    private fun countOnTheButton(): Int {
        val button = device.wait(Until.findObject(By.text(NEW_MESSAGES)), TIMEOUT_MS)
        assertNotNull("No count on the button", button)
        return button.text.substringBefore(' ').toInt()
    }

    private fun activity(): Activity? {
        var shown: Activity? = null
        instrumentation.runOnMainSync {
            shown = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull { it is MainActivity }
        }
        return shown
    }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private companion object {
        /** In each of the two chats. */
        const val PER_SECOND = 10
        const val FILLED = 150
        const val MANY = 300

        /** Unless told otherwise, a chat keeps 500 messages. */
        const val MORE_THAN_KEPT = 600

        /** What may arrive on top while the tabs change, on a slow emulator. */
        const val MOST_MEANWHILE = 150
        const val SETTLED_MS = 1_500L
        const val TIMEOUT_MS = 10_000L
        const val CLOSED_MS = 12_000L

        /** The button's text on a phone set to English. */
        val NEW_MESSAGES: Pattern = Pattern.compile("[0-9]+ new messages")
    }
}
