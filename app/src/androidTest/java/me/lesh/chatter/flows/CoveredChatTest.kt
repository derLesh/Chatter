package me.lesh.chatter.flows

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.chat.CHAT_LIST_TAG
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_MESSAGE
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A chat is only looked at while nothing covers it: a mention that arrives behind the settings, a
 * picture shown full screen or a user card is not read.
 */
@RunWith(AndroidJUnit4::class)
class CoveredChatTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun openTheChat() {
        device.setOrientationNatural()
        runBlocking {
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
            app.container.channels.add(CHANNEL)
        }
        open(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertTrue(device.wait(Until.hasObject(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
    }

    @After
    fun closeTheChat() {
        device.unfreezeRotation()
        val activity = activity()
        instrumentation.runOnMainSync { activity?.finish() }
        // The benchmark runner brings back its own activity before the next test, and waits 45
        // seconds for nothing while this one is still closing.
        waitFor { activity?.isDestroyed != false }
        runBlocking { app.container.channels.remove(CHANNEL) }
    }

    @Test
    fun theSettingsCoverTheChat() {
        assertTrue("The open chat is not watched", waitFor { isWatched() })
        openTheSettings()
        assertTrue("The chat is still watched behind the settings", waitFor { !isWatched() })
        device.pressBack()
        assertTrue(device.wait(Until.hasObject(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
        assertTrue("The chat is not watched again", waitFor { isWatched() })
    }

    @Test
    fun comingBackToTheSettingsShowsNoChat() {
        openTheSettings()
        device.pressHome()
        assertTrue(waitFor { activity() == null })
        open(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        assertTrue(waitFor { activity() != null })
        SystemClock.sleep(SETTLED_MS)
        assertFalse("The chat is watched behind the settings", isWatched())
    }

    @Test
    fun aMentionBehindAPictureIsMissed() = aMentionBehindIsMissed(::openAPicture)

    @Test
    fun aMentionBehindAUserCardIsMissed() = aMentionBehindIsMissed(::openAUserCard)

    private fun aMentionBehindIsMissed(cover: () -> Unit) {
        cover()
        val mention = mentionGoesBy()
        assertTrue("Seen behind the cover", mention in missed())
        device.pressBack()
        assertTrue("No button for the mention", device.wait(Until.hasObject(By.desc(missedButton())), TIMEOUT_MS))
        assertTrue("The chat is not watched again", waitFor { isWatched() })
    }

    @Test
    fun aMentionOnScreenOnceThePictureClosesIsSeen() = aMentionOnScreenAfterwardsIsSeen(::openAPicture)

    @Test
    fun aMentionOnScreenOnceTheUserCardClosesIsSeen() = aMentionOnScreenAfterwardsIsSeen(::openAUserCard)

    private fun aMentionOnScreenAfterwardsIsSeen(cover: () -> Unit) {
        cover()
        val mention = mention()
        SystemClock.sleep(SETTLED_MS)
        assertTrue("Seen behind the cover", mention in missed())
        device.pressBack()
        assertTrue("Not seen on screen", waitFor { mention !in missed() })
    }

    @Test
    fun aMentionSeenBeforeTheUserCardOpenedStaysSeen() {
        fillTheChat()
        val mention = mention()
        assertTrue("Not seen on screen", waitFor { mention !in missed() })
        holdTheNewestMessage()
        // What the inbox does with one that was unread when the chat came back.
        app.container.missedMentions.add(listOf(mention), account = null)
        SystemClock.sleep(SETTLED_MS)
        assertFalse("Missed although it was on screen", mention in missed())
    }

    @Test
    fun aPictureStillCoversTheChatAfterTurningThePhone() = turningThePhoneKeepsTheChatCovered(::openAPicture)

    @Test
    fun aUserCardStillCoversTheChatAfterTurningThePhone() = turningThePhoneKeepsTheChatCovered(::openAUserCard)

    private fun turningThePhoneKeepsTheChatCovered(cover: () -> Unit) {
        cover()
        val upright = activity()
        var watchedMeanwhile = false
        val watching = CoroutineScope(Dispatchers.Unconfined).launch {
            app.container.chat.windows.watched.collect { if (CHANNEL in it) watchedMeanwhile = true }
        }
        device.setOrientationLeft()
        assertTrue("The phone did not turn", waitFor { activity().let { it != null && it !== upright } })
        val mention = mentionGoesBy()
        watching.cancel()
        assertFalse("The chat was watched behind the cover", watchedMeanwhile)
        assertTrue("Seen behind the cover", mention in missed())
        device.pressBack()
        assertTrue("The chat is not watched again", waitFor { isWatched() })
        assertTrue("No button for the mention", device.wait(Until.hasObject(By.desc(missedButton())), TIMEOUT_MS))
    }

    @Test
    fun closingAPictureOverAnotherScreenLeavesTheChatCovered() {
        openAPicture()
        openTheChatters()
        device.pressBack()
        assertTrue("The picture is still open", device.wait(Until.gone(By.desc(PICTURE)), TIMEOUT_MS))
        SystemClock.sleep(SETTLED_MS)
        assertFalse("The chat is watched behind the other screen", isWatched())
        device.pressBack()
        assertTrue("The chat is not watched again", waitFor { isWatched() })
    }

    @Test
    fun aUserCardGoneWithItsChatCoversItNoLonger() {
        openAUserCard()
        openTheChatters()
        assertTrue("The user card is still open", device.wait(Until.gone(By.text(copy())), TIMEOUT_MS))
        assertFalse("The chat is watched behind the other screen", isWatched())
        device.pressBack()
        assertTrue("The chat is not watched again", waitFor { isWatched() })
    }

    @Test
    fun aMessageAskedForClosesThePicture() = aMessageAskedForUncoversTheChat(::openAPicture)

    @Test
    fun aMessageAskedForClosesTheUserCard() = aMessageAskedForUncoversTheChat(::openAUserCard)

    private fun aMessageAskedForUncoversTheChat(cover: () -> Unit) {
        cover()
        val mention = mentionGoesBy()
        open(Intent.FLAG_ACTIVITY_SINGLE_TOP) { putExtra(EXTRA_CHANNEL, CHANNEL).putExtra(EXTRA_MESSAGE, mention) }
        assertTrue("The chat is still covered", waitFor { isWatched() })
        assertTrue("The mention is not on screen", device.wait(Until.hasObject(By.textContains(MENTION)), TIMEOUT_MS))
        assertTrue("Not seen on screen", waitFor { mention !in missed() })
    }

    /** More than a screen, or the mention would still be on it after the messages that follow. */
    private fun fillTheChat() = repeat(FILLED) { app.container.chat.postNotice(CHANNEL, "earlier message $it") }

    private fun openAUserCard() {
        fillTheChat()
        assertTrue("The open chat is not watched", waitFor { isWatched() })
        holdTheNewestMessage()
    }

    private fun holdTheNewestMessage() {
        val newest = By.textContains("earlier message ${FILLED - 1}")
        assertTrue("No messages in the chat", device.wait(Until.hasObject(newest), TIMEOUT_MS))
        SystemClock.sleep(SETTLED_MS)
        device.findObject(newest).longClick()
        assertTrue("No user card", device.wait(Until.hasObject(By.text(copy())), TIMEOUT_MS))
        SystemClock.sleep(SETTLED_MS)
    }

    private fun copy() = app.getString(R.string.action_copy)

    private fun openTheChatters() {
        ViewModelProvider(activity() as ComponentActivity)[MainViewModel::class.java].openChatters.value = CHANNEL
        SystemClock.sleep(SETTLED_MS)
    }

    private fun openAPicture() {
        fillTheChat()
        val picture = File(app.cacheDir, "covered.png")
        picture.outputStream().use { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        app.container.chat.postNotice(CHANNEL, "picture", listOf(Segment.Gif(PICTURE, picture.toURI().toString())))
        assertTrue("No picture in the chat", device.wait(Until.hasObject(By.desc(PICTURE)), TIMEOUT_MS))
        // It moves up while it loads, and a tap would go to where it was.
        SystemClock.sleep(SETTLED_MS)
        assertTrue("The open chat is not watched", waitFor { isWatched() })
        device.findObject(By.desc(PICTURE)).click()
        assertTrue("The chat is still watched behind the picture", waitFor { !isWatched() })
        SystemClock.sleep(SETTLED_MS)
    }

    /** One the user missed, as a guest is mentioned by nobody. Returns its id. */
    private fun mention(): String {
        app.container.chat.postNotice(CHANNEL, MENTION)
        var written: String? = null
        waitFor {
            written = runBlocking { app.container.chat.shownIn(CHANNEL) }.firstOrNull { it.text == MENTION }?.id
            written != null
        }
        val id = checkNotNull(written)
        app.container.missedMentions.add(listOf(id), account = null)
        return id
    }

    /** A mention and enough after it to push it off the screen. */
    private fun mentionGoesBy(): String {
        val id = mention()
        SystemClock.sleep(SETTLED_MS)
        repeat(FILLED) { app.container.chat.postNotice(CHANNEL, "message $it") }
        SystemClock.sleep(SETTLED_MS)
        return id
    }

    private fun missed() = app.container.missedMentions.keys.value

    private fun missedButton() = app.resources.getQuantityString(R.plurals.missed_mentions_open, 1, "1")

    private fun open(flag: Int, extras: Intent.() -> Unit = {}) =
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flag).apply(extras))

    private fun openTheSettings() {
        val settings = device.wait(Until.findObject(By.desc(app.getString(R.string.settings))), TIMEOUT_MS)
        assertNotNull("No button for the settings", settings)
        settings.click()
        assertTrue(device.wait(Until.gone(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
    }

    private fun isWatched() = app.container.chat.windows.isWatching(CHANNEL)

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
        const val CHANNEL = "chatter_test_covered"
        const val PICTURE = "a picture"
        const val MENTION = "somebody mentioned you"
        const val FILLED = 80
        const val SETTLED_MS = 1_000L
        const val TIMEOUT_MS = 10_000L
    }
}
