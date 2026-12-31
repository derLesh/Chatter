package me.lesh.chatter.flows

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.bubble.BubbleActivity
import me.lesh.chatter.ui.readAsGuest
import me.lesh.chatter.ui.waitFor
import me.lesh.chatter.util.EXTRA_CHANNEL
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Pictures on the send screen are files, and after Android ended the app only the main window knows
 * which of them it brings back.
 */
@RunWith(AndroidJUnit4::class)
class LeftPicturesTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val picture = File(app.cacheDir, "picture/left").apply {
        parentFile!!.mkdirs()
        writeBytes(byteArrayOf(1))
    }

    @Before
    fun withoutLogin() = readAsGuest()

    @Test
    fun onlyTheMainWindowDeletesPicturesNobodyBringsBack() {
        val bubble = Intent(app, BubbleActivity::class.java).putExtra(EXTRA_CHANNEL, "chatter_test_bubble")
        ActivityScenario.launch<BubbleActivity>(bubble).use {
            SystemClock.sleep(SETTLED_MS)
            assertTrue("The bubble deleted a picture of the main window", picture.exists())
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue("The main window left a picture nobody needs", waitFor { !picture.exists() })
        }
    }

    private companion object {
        const val SETTLED_MS = 2_000L
    }
}
