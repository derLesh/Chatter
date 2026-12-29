package me.lesh.chatter.flows

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.ui.chat.CHAT_LIST_TAG
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A chat is only looked at while no other screen covers it: a mention that arrives behind the
 * settings is not read.
 */
@RunWith(AndroidJUnit4::class)
class CoveredChatTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun openTheChat() {
        runBlocking {
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
            app.container.channels.add(CHANNEL)
        }
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        assertTrue(device.wait(Until.hasObject(By.res(CHAT_LIST_TAG)), TIMEOUT_MS))
    }

    @After
    fun closeTheChat() {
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
        app.startActivity(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        assertTrue(waitFor { activity() != null })
        SystemClock.sleep(SETTLED_MS)
        assertFalse("The chat is watched behind the settings", isWatched())
    }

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
        const val SETTLED_MS = 1_000L
        const val TIMEOUT_MS = 10_000L
    }
}
