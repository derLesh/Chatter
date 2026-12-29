package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A conversation that answers someone the user blocked. */
@RunWith(AndroidJUnit4::class)
class BlockedInThreadTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var answered = 0

    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun theButtonShowsWhatTheBlockedPersonWrote() = withTheSheet {
        buttons().single { it.said == context.getString(R.string.thread_blocked_show) }.click()
        assertUncovered()
    }

    @Test
    fun aTapOnTheLineAboveAReplyShowsItToo() = withTheSheet {
        buttons().single { it.said == context.getString(R.string.reply_to_blocked) }.click()
        assertUncovered()
    }

    private fun assertUncovered() {
        val said = screenReaderStops().map { it.said }
        // As the first message, and above the reply to it.
        assertEquals("Read out: $said", 2, said.count { NAME in it && WORDS in it })
        assertEquals("Answered instead of only showing it", 0, answered)
    }

    private fun withTheSheet(test: () -> Unit) = showing({
        val context = LocalContext.current
        ThreadSheet(
            threadId = ROOT,
            following = null,
            onFollow = {},
            messages = remember { MutableStateFlow(listOf(reply)) },
            style = rememberChatStyle(Settings(), emptyMap(), blocked = setOf(NAME.lowercase())),
            imageLoader = remember { ImageLoader(context) },
            partners = emptyMap(),
            onAnswer = { answered++ },
            onDismiss = {},
            input = { Spacer(Modifier.height(80.dp)) },
        )
    }) {
        assertEquals(emptyList<String>(), screenReaderStops().map { it.said }.filter { NAME in it || WORDS in it })
        test()
    }

    private val reply = ChatItem(
        id = "1",
        channel = "channel",
        kind = MessageKind.Chat,
        timestamp = 1_790_000_000_000L,
        login = "chatter",
        displayName = "Chatter",
        text = "the answer",
        body = MessageBody.from(object : MessageBody.Source {
            override fun segments() = listOf(Segment.Text("the answer"))
            override fun badges() = emptyList<Badge>()
            override fun quote() = listOf(Segment.Text(WORDS))
        }),
        reply = ReplyInfo(ROOT, NAME.lowercase(), NAME, WORDS, threadId = ROOT),
    )

    private companion object {
        const val ROOT = "root"
        const val NAME = "Unwanted"
        const val WORDS = "old words"
    }
}
