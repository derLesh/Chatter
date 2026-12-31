package me.lesh.chatter.ui.settings

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the sheet for blocking someone says when Twitch tells nothing. */
@RunWith(AndroidJUnit4::class)
class BlockUserSheetTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aGuestIsAskedToLogInInsteadOfToldThatNobodyWasFound() = showing({ BlockedUsersPage(filtersViewModel {}) }) {
        buttons().first { app.getString(R.string.block_user_title) in it.said }.click()
        SystemClock.sleep(1_500)
        val field = screenReaderStops().single { SemanticsActions.SetText in it.config }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { field.config[SemanticsActions.SetText].action!!(AnnotatedString("mila")) }
        SystemClock.sleep(3_000)
        val said = screenReaderStops().map { it.said }
        assertEquals("Said $said", listOf(true, false), listOf(R.string.block_user_login, R.string.block_user_none_found).map { app.getString(it) in said })
    }
}
