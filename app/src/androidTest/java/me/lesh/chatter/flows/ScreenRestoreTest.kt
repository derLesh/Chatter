package me.lesh.chatter.flows

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.util.EXTRA_CHANNEL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The settings stay open, on the page the user was on and with the form being filled in, when Android
 * recreates the activity, as it does when the phone turns or the process comes back.
 *
 * Read as a guest without channels: no login, and no message arrives to change the screen.
 */
@RunWith(AndroidJUnit4::class)
class ScreenRestoreTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun theSettingsPageComesBack() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap(By.desc(app.getString(R.string.settings)))
            expect(By.text(app.getString(R.string.settings_appearance)))
            scrollTo(By.text(app.getString(R.string.settings_filters))).click()
            expect(By.text(app.getString(R.string.settings_keywords)))
            expect(By.text(app.getString(R.string.settings_mute_keywords)))
            expect(By.text(app.getString(R.string.settings_rules)))

            activity.recreate()
            expect(By.text(app.getString(R.string.settings_rules)))
        }
    }

    /**
     * Android saves the screen as the app is left, and that must not come back in settings opened anew.
     * Where the list is scrolled to stands for all of it, such as Twitch's login page, which a guest has not.
     */
    @Test
    fun settingsOpenedAnewForgetWhereTheAppWasLeft() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val first = By.text(app.getString(R.string.settings_appearance))
            tap(By.desc(app.getString(R.string.settings)))
            expect(first)
            device.findObject(By.scrollable(true)).fling(Direction.DOWN)
            assertTrue(device.wait(Until.gone(first), TIMEOUT_MS))

            device.pressHome()
            assertTrue(device.wait(Until.gone(By.pkg(app.packageName)), TIMEOUT_MS))
            app.startActivity(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            val back = By.desc(app.getString(R.string.back))
            expect(back)
            device.pressBack()
            assertTrue(device.wait(Until.gone(back), TIMEOUT_MS))

            tap(By.desc(app.getString(R.string.settings)))
            expect(first)
        }
    }

    @Test
    fun theBrowserSettingsSurviveRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap(By.desc(app.getString(R.string.settings)))
            expect(By.text(app.getString(R.string.settings_appearance)))
            scrollTo(By.text(app.getString(R.string.settings_browser))).click()
            val inApp = By.text(app.getString(R.string.settings_links_in_app))
            expect(inApp)

            activity.recreate()
            expect(inApp)
            scrollTo(By.text(app.getString(R.string.settings_full_links)))
        }
    }

    @Test
    fun aFormStaysOpenWithItsTextAndTheNextOneStartsWithItsOwn() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap(By.desc(app.getString(R.string.settings)))
            expect(By.text(app.getString(R.string.settings_appearance)))
            scrollTo(By.text(app.getString(R.string.settings_media))).click()
            expect(By.text(app.getString(R.string.settings_show_gifs)))
            scrollTo(By.text(app.getString(R.string.settings_image_hosts))).click()
            val (first, second) = app.container.settings.settings.value.imageHosts
            val field = By.clazz("android.widget.EditText")
            tap(By.desc(app.getString(R.string.settings_image_hosts_edit_one, first)))
            expect(field)
            device.findObject(field).text = "typed.example"

            activity.recreate()
            expect(By.copy(field).text("typed.example"))
            tap(By.text(app.getString(R.string.cancel)))
            tap(By.desc(app.getString(R.string.settings_image_hosts_edit_one, second)))
            expect(By.copy(field).text(second))
        }
    }

    /** As a tap on a notification or a channel's shortcut does while the settings are open. */
    @Test
    fun aChatAskedForFromOutsideClosesTheSettings() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap(By.desc(app.getString(R.string.settings)))
            expect(By.text(app.getString(R.string.settings_appearance)))
            scenario.onActivity { activity ->
                activity.startActivity(
                    Intent(activity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(EXTRA_CHANNEL, "forsen"),
                )
            }
            expect(By.desc(app.getString(R.string.settings)))
            assertTrue(device.wait(Until.gone(By.text(app.getString(R.string.settings_appearance))), TIMEOUT_MS))
        }
    }

    /** Drafts live in the window. The test opens it as a notification does: not from the home screen. */
    @Test
    fun backOutOfTheChatKeepsTheWindow() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            expect(By.desc(app.getString(R.string.settings)))
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.pkg(app.packageName)), TIMEOUT_MS))
            assertEquals(Lifecycle.State.CREATED, scenario.state)
            // The scenario waits 45 seconds before it gives up closing a window in the background.
            scenario.onActivity { it.finishAndRemoveTask() }
        }
    }

    /** A guest has no mentions or whispers, so the chat offers no inbox at all. */
    @Test
    fun aGuestHasNoInbox() {
        ActivityScenario.launch(MainActivity::class.java).use {
            expect(By.desc(app.getString(R.string.settings)))
            assertNull(device.findObject(By.desc(app.getString(R.string.inbox_title))))
        }
    }

    private fun tap(selector: BySelector) {
        expect(selector)
        device.findObject(selector).click()
    }

    /** The CI emulator's screen is short, so a category low on the page may need scrolling to. */
    private fun scrollTo(selector: BySelector): UiObject2 {
        val found = device.findObject(selector)
            ?: device.findObject(By.scrollable(true))?.scrollUntil(Direction.DOWN, Until.findObject(selector))
        assertNotNull("Not on screen, even after scrolling: $selector", found)
        return found!!
    }

    private fun expect(selector: BySelector) {
        assertTrue("Not on screen: $selector", device.wait(Until.hasObject(selector), TIMEOUT_MS))
    }

    private companion object {
        /** Long enough for a slow emulator to start the app; a missing screen fails only then. */
        const val TIMEOUT_MS = 10_000L
    }
}
