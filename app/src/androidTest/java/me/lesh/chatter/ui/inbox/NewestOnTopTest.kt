package me.lesh.chatter.ui.inbox

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.ModActivityEntry
import me.lesh.chatter.chat.conversationsOf
import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.eventsub.ModTarget
import me.lesh.chatter.ui.mod.ModActivityPage
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Lists with the newest entry on top show a new one to whoever is at the top, and nobody else is moved by it. */
@RunWith(AndroidJUnit4::class)
class NewestOnTopTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity

    private var whispers by mutableStateOf(List(30) { whisper(it) })
    private var mentions by mutableStateOf(List(30) { mention(it) })
    private var actions by mutableStateOf(List(30) { action(it) })
    private var query by mutableStateOf<String?>(null)

    /** The login screen moves all the time, and a test waits for the screen to come to rest. */
    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aNewWhisperShowsAtTheTop() = showing({ Inbox(INBOX_TAB_WHISPERS) }) {
        assertNotNull(rowTop("whisper 0."))
        change { whispers = listOf(whisper(-1)) + whispers }
        assertNotNull("The new whisper is out of sight", rowTop("whisper -1."))
    }

    @Test
    fun aConversationThatMovesUpShowsAtTheTop() = showing({ Inbox(INBOX_TAB_WHISPERS) }) {
        change { whispers = listOf(whisper(-1, person = 20)) + whispers }
        assertNotNull("The conversation is out of sight", rowTop("whisper -1."))
    }

    @Test
    fun aNewWhisperLeavesAScrolledListAlone() = showing({ Inbox(INBOX_TAB_WHISPERS) }) {
        scrollTo(10)
        val before = rowTop("whisper 12.")
        assertNotNull(before)
        change { whispers = listOf(whisper(-1)) + whispers }
        assertEquals(before, rowTop("whisper 12."))
    }

    @Test
    fun theFirstConversationOnScreenMovesUpAlone() = showing({ Inbox(INBOX_TAB_WHISPERS) }) {
        scrollTo(10)
        val first = (0 until 30).first { rowTop("whisper $it.") != null }
        val next = "whisper ${first + 2}."
        val before = rowTop(next)
        change { whispers = listOf(whisper(-1, person = first)) + whispers }
        assertNull("The list went to the top with it", rowTop("whisper -1."))
        assertEquals(before, rowTop(next))
    }

    @Test
    fun theFirstMentionOfADayShowsAtTheTop() = showing({ Inbox(INBOX_TAB_MENTIONS) }) {
        change { mentions = listOf(mention(-1, at = NOW + DAY)) + mentions }
        assertNotNull("The new mention is out of sight", rowTop("mention -1."))
    }

    @Test
    fun aNewMentionLeavesAScrolledListAlone() = showing({ Inbox(INBOX_TAB_MENTIONS) }) {
        scrollTo(10)
        val before = rowTop("mention 12.")
        assertNotNull(before)
        change { mentions = listOf(mention(-1, at = NOW + DAY)) + mentions }
        assertEquals(before, rowTop("mention 12."))
    }

    @Test
    fun aPersonFoundLaterShowsAboveTheWhispers() {
        query = "whisper 1"
        whispers = whispers + whisper(40, name = "whisperer")
        showing({ Inbox(INBOX_TAB_WHISPERS) }) {
            assertNull(rowTop("whisper 40."))
            change { query = "whisper" }
            assertNotNull("The person is out of sight", rowTop("whisper 40."))
        }
    }

    @Test
    fun aNewModActionShowsAtTheTop() = showing({ ModActivityPage("Channel", actions, reportedByTwitch = true, onBack = {}) }) {
        change { actions = listOf(action(-1)) + actions }
        assertNotNull("The new action is out of sight", rowTop("chatter-1."))
    }

    @Test
    fun aNewModActionLeavesAScrolledListAlone() = showing({ ModActivityPage("Channel", actions, reportedByTwitch = true, onBack = {}) }) {
        scrollTo(10)
        val before = rowTop("chatter12.")
        assertNotNull(before)
        change { actions = listOf(action(-1)) + actions }
        assertEquals(before, rowTop("chatter12."))
    }

    @Composable
    private fun Inbox(tab: Int) = InboxContent(
        pager = rememberPagerState(initialPage = tab) { 3 },
        mentions = mentions,
        conversations = conversationsOf(whispers),
        mentionUnread = 0,
        whisperUnread = 0,
        info = emptyMap(),
        pictures = emptyMap(),
        nameOf = { _, displayName -> displayName },
        nicknames = emptyMap(),
        ownLogin = "me",
        imageLoader = remember { ImageLoader(activity) },
        snackbar = remember { SnackbarHostState() },
        whisperQuery = query,
        onWhisperQuery = {},
        onBack = {},
        onOpenMention = {},
        onOpenConversation = {},
        onOpenWhisper = { _, _ -> },
        onNewWhisper = {},
        onMarkAllRead = {},
        onClear = {},
        savedTab = {},
    )

    private fun showing(content: @Composable () -> Unit, test: () -> Unit) {
        // Not an ActivityScenario; see MovingChatTouchTest.
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            change { activity.setContent { ChatterTheme { content() } } }
            test()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
            while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
        }
    }

    private fun change(change: () -> Unit) {
        instrumentation.runOnMainSync(change)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun scrollTo(row: Int) = change {
        nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollToIndex)?.takeIf { _ -> SemanticsProperties.VerticalScrollAxisRange in it.config } }
            .action!!.invoke(row)
    }

    /** Where [text] is drawn, in pixels from the top; null while any of it is out of sight. */
    private fun rowTop(text: String): Float? {
        var top: Float? = null
        instrumentation.runOnMainSync {
            top = nodes()
                .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { text in it.text } == true }
                .map { it.boundsInWindow to it.size.height }
                .firstOrNull { (seen, height) -> height > 0 && seen.height >= height - 1 }
                ?.first?.top
        }
        return top
    }

    private fun nodes(): List<SemanticsNode> =
        checkNotNull(activity.findViewById<View>(android.R.id.content).composeRoot()).semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)

    private fun View.composeRoot(): RootForTest? = when (this) {
        is RootForTest -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
        else -> null
    }

    private fun whisper(number: Int, person: Int = number, name: String = "person$person") =
        InboxWhisper("w$number", name, displayName = name, text = "whisper $number.", timestamp = NOW - number * MINUTE, read = true)

    private fun mention(number: Int, at: Long = NOW - number * MINUTE) =
        InboxMention("m$number", "channel", login = "chatter", displayName = "Chatter", text = "mention $number.", timestamp = at, read = true)

    private fun action(number: Int) =
        ModActivityEntry(id = 100L - number, at = NOW - number * MINUTE, moderator = "mod", action = ModAction.Ban(ModTarget("1", "chatter$number"), null))

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE

        /** Midday in Europe, so all rows are of one day. */
        const val NOW = 1_764_068_400_000L
        const val SETTLED_MS = 1_200L
        const val CLOSED_MS = 5_000L
    }
}
