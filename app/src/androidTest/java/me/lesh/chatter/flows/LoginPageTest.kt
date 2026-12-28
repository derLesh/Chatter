package me.lesh.chatter.flows

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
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
import me.lesh.chatter.ui.MainViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Twitch's login page over the settings, as opened to add an account, while Android recreates the
 * activity. Nobody logs in here.
 */
@RunWith(AndroidJUnit4::class)
class LoginPageTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val loginPage = By.pkg(app.packageName).clazz("android.webkit.WebView")

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @After
    fun turnBack() {
        device.setOrientationNatural()
    }

    @Test
    fun theLoginPageStaysOpenWhenThePhoneTurns() = onTheLoginPage {
        device.setOrientationLeft()
        device.wait(Until.gone(loginPage), GONE_MS)
        expect(loginPage)
    }

    @Test
    fun theLoginPageStaysOpenWhenAndroidRecreatesTheWindow() = onTheLoginPage { scenario ->
        scenario.recreate()
        expect(loginPage)
    }

    @Test
    fun aClosedLoginPageStaysClosed() = onTheLoginPage { scenario ->
        scenario.recreate()
        expect(loginPage)
        device.pressBack()
        expect(By.text(app.getString(R.string.settings_account)))
        scenario.recreate()
        expect(By.text(app.getString(R.string.settings_account)))
        assertTrue("The login page came back", !device.wait(Until.hasObject(loginPage), GONE_MS))
    }

    private fun onTheLoginPage(test: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            expect(By.desc(app.getString(R.string.settings)))
            scenario.onActivity { ViewModelProvider(it)[MainViewModel::class.java].requestedLogin.value = true }
            expect(loginPage)
            try {
                test(scenario)
            } finally {
                // Closing it is left to the scenario otherwise, which takes 45 seconds here.
                scenario.onActivity { it.finishAndRemoveTask() }
            }
        }
    }

    private fun expect(selector: BySelector) {
        assertTrue("Not on screen: $selector", device.wait(Until.hasObject(selector), TIMEOUT_MS))
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val GONE_MS = 3_000L
    }
}
