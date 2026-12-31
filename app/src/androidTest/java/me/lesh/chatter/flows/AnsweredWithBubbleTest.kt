package me.lesh.chatter.flows

import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MentionEvent
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.service.ChatNotifier
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.bubble.BubbleActivity
import me.lesh.chatter.util.ChannelIcons
import me.lesh.chatter.util.EXTRA_CHANNEL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Android deletes a bubble, and the text written in it, together with its notification. */
@RunWith(AndroidJUnit4::class)
class AnsweredWithBubbleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val notifier = with(app.container) {
        ChatNotifier(
            app,
            channels,
            helix,
            MutableStateFlow(Settings(bubbles = true)),
            ChannelIcons(app, channels, imageLoader),
            dataSaving.active,
            nicknameOf = { null },
            whispersWith = { _, _ -> emptyList() },
            activeAccount = { ACCOUNT },
            scope,
        )
    }

    @Before
    fun allowNotifications() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
        }
    }

    @After
    fun closeTheBubble() {
        listOf(BUBBLE, NO_BUBBLE).forEach { notifier.clear(it) }
        val bubbles = bubbles()
        instrumentation.runOnMainSync { bubbles.forEach { it.finishAndRemoveTask() } }
        waitFor { bubbles.all { it.isDestroyed } }
    }

    @Test
    fun theNotificationOfABubbleStaysAsItIs() {
        openTheBubble()
        mention(BUBBLE)
        assertStaysAsItIs()
    }

    @Test
    fun anAnswerThatWasNotSentIsNotAnnouncedAgainInTheBubble() {
        openTheBubble()
        mention(BUBBLE)
        runBlocking { notifier.showSendFailed(BUBBLE, "an answer") }
        assertStaysAsItIs()
    }

    private fun assertStaysAsItIs() {
        mention(NO_BUBBLE)
        val before = checkNotNull(shown(BUBBLE))
        notifier.clearAnswered(BUBBLE)
        notifier.clearAnswered(NO_BUBBLE)
        assertTrue("The one without a bubble is still there", waitFor { shown(NO_BUBBLE) == null })
        assertEquals("Removed or posted again", before.postTime, shown(BUBBLE)?.postTime)
    }

    /** As Android opens it from the notification, in a task of its own. */
    private fun openTheBubble() {
        app.startActivity(
            Intent(app, BubbleActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData("chatter://channel/$BUBBLE".toUri())
                .putExtra(EXTRA_CHANNEL, BUBBLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
        assertTrue("The bubble did not open", waitFor { bubbles().isNotEmpty() })
    }

    private fun bubbles(): List<BubbleActivity> {
        var open = emptyList<BubbleActivity>()
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            open = Stage.entries.filter { it != Stage.DESTROYED }.flatMap(monitor::getActivitiesInStage).filterIsInstance<BubbleActivity>()
        }
        return open
    }

    private fun mention(channel: String) {
        val item = ChatItem(
            id = "mention-$channel",
            channel = channel,
            kind = MessageKind.Chat,
            timestamp = System.currentTimeMillis(),
            login = "someone",
            text = "hello",
            isMention = true,
        )
        runBlocking { notifier.notify(listOf(MentionEvent(item, seen = false, owner = ACCOUNT, number = 1)), ACCOUNT) { false } }
        assertTrue("No notification", waitFor { shown(channel) != null })
    }

    private fun shown(channel: String): StatusBarNotification? =
        notifications.activeNotifications.firstOrNull { it.tag == ChatNotifier.mentionTag(channel) }

    private fun waitFor(condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private companion object {
        const val BUBBLE = "chatter_test_bubble"
        const val NO_BUBBLE = "chatter_test_no_bubble"
        const val ACCOUNT = "1"
        const val TIMEOUT_MS = 10_000L
    }
}
