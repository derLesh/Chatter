package me.lesh.chatter.flows

import android.content.Intent
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.ui.closeWindow
import me.lesh.chatter.ui.readAsGuest
import me.lesh.chatter.ui.waitFor
import me.lesh.chatter.util.EXTRA_CHANNEL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Going along with a raid from the pill over the chat, in made-up channels read as a guest. */
@RunWith(AndroidJUnit4::class)
class RaidOfferTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val chat = app.container.chat
    private val pill = By.text(app.getString(R.string.raid_offer, RAIDING, TARGET_NAME))

    @Before
    fun openTheChat() {
        readAsGuest()
        runBlocking {
            app.container.channels.add(RAIDING)
            app.container.channels.add(OTHER)
        }
        open(RAIDING, Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    @After
    fun closeTheChat() {
        activity()?.closeWindow()
        runBlocking { listOf(RAIDING, OTHER, TARGET).forEach { app.container.channels.remove(it) } }
    }

    @Test
    fun aNewChannelIsAddedAndTheRaidingOneStays() {
        raid()
        tap(R.string.add)
        assertShown(TARGET)
        assertEquals(listOf(RAIDING, OTHER, TARGET), app.container.channels.channels.value)
        open(RAIDING)
        assertTrue("Offered again", device.wait(Until.gone(pill), TIMEOUT_MS))
    }

    @Test
    fun anOpenChannelIsOnlySwitchedTo() {
        runBlocking { app.container.channels.add(TARGET) }
        raid()
        tap(R.string.open)
        assertShown(TARGET)
        assertEquals(listOf(RAIDING, OTHER, TARGET), app.container.channels.channels.value)
    }

    @Test
    fun theOfferStaysInItsChatAndSurvivesTheHomeScreen() {
        raid()
        open(OTHER)
        assertTrue("Shown in another chat", device.wait(Until.gone(pill), TIMEOUT_MS))
        device.pressHome()
        open(RAIDING)
        find(pill)
        find(By.desc(app.getString(R.string.raid_offer_close))).click()
        assertTrue("Still there", device.wait(Until.gone(pill), TIMEOUT_MS))
        assertEquals("Nothing switches by itself", RAIDING, chat.activePage.value)
    }

    private fun raid() {
        chat.raids.onRaid(RAIDING, EventSubEvent.Raided("1", RAIDING, targetLogin = TARGET, targetName = TARGET_NAME))
        find(pill)
    }

    private fun open(channel: String, flag: Int = Intent.FLAG_ACTIVITY_SINGLE_TOP) {
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flag).putExtra(EXTRA_CHANNEL, channel),
        )
        assertShown(channel)
    }

    private fun assertShown(channel: String) {
        waitFor(TIMEOUT_MS) { chat.activePage.value == channel }
        assertEquals(channel, chat.activePage.value)
    }

    /** Once the button rests: the pill slides in and moves with the status below it, and a tap on the way would miss. */
    private fun tap(button: Int) {
        val label = By.text(app.getString(button))
        var before: Rect? = null
        val rests = waitFor(TIMEOUT_MS) {
            val now = find(label).visibleBounds
            (now == before).also {
                before = now
                Thread.sleep(RESTS_MS)
            }
        }
        assertTrue("Still moving", rests)
        find(label).click()
    }

    private fun find(what: BySelector) = device.wait(Until.findObject(what), TIMEOUT_MS).also { assertNotNull("No $what", it) }

    private companion object {
        const val RAIDING = "chatter_test_raiding"
        const val OTHER = "chatter_test_other"
        const val TARGET = "chatter_test_target"
        const val TARGET_NAME = "Chatter_Test_Target"
        const val TIMEOUT_MS = 10_000L
        const val RESTS_MS = 300L
    }
}
