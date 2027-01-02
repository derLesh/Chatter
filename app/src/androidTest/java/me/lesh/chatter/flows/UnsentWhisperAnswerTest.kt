package me.lesh.chatter.flows

import android.app.NotificationManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.service.ChatNotifier
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.util.ChannelIcons
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The notification is the only place that keeps the text of an answer that was not sent. */
@RunWith(AndroidJUnit4::class)
class UnsentWhisperAnswerTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private var conversation = listOf(whisper("theirs", read = true))
    private val notifier = with(app.container) {
        ChatNotifier(
            app,
            channels,
            helix,
            MutableStateFlow(Settings()),
            ChannelIcons(app, channels, imageLoader),
            dataSaving.active,
            nicknameOf = { null },
            whispersWith = { _, _ -> conversation },
            activeAccount = { ACCOUNT },
            scope,
        )
    }

    @Before
    fun allowNotifications() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(app.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { notifier.showWhisperFailed(ACCOUNT, LOGIN, USER_ID, id = "answer", text = "hello", reason = "Not sent") }
        assertTrue("No notification", waitFor { shown() != null })
    }

    @After
    fun takeItAway() = shown()?.let { notifications.cancel(it.tag, it.id) } ?: Unit

    @Test
    fun itStaysWhenTheInboxChangesElsewhere() {
        val before = checkNotNull(shown())
        runBlocking { notifier.refreshWhispers() }
        SystemClock.sleep(SETTLED_MS)
        assertNotNull("The unsent answer is gone", shown())
        assertEquals("Posted again", before.postTime, shown()?.postTime)
    }

    @Test
    fun itGoesOnceTheAnswerTurnsOutSent() {
        conversation = listOf(whisper("answer", outgoing = true)) + conversation
        runBlocking { notifier.refreshWhispers() }
        assertTrue("Still told as not sent", waitFor { shown() == null })
    }

    private fun whisper(id: String, read: Boolean = true, outgoing: Boolean = false) = InboxWhisper(
        id = id,
        login = LOGIN,
        displayName = LOGIN,
        text = "hi",
        timestamp = 1L,
        read = read,
        outgoing = outgoing,
        owner = ACCOUNT,
        userId = USER_ID,
    )

    private fun shown(): StatusBarNotification? = notifications.activeNotifications.firstOrNull { it.tag == USER_ID }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private companion object {
        const val LOGIN = "chatter_test_friend"
        const val USER_ID = "chatter-test-friend"
        const val ACCOUNT = "chatter-test-account"
        const val SETTLED_MS = 500L
        const val TIMEOUT_MS = 10_000L
    }
}
