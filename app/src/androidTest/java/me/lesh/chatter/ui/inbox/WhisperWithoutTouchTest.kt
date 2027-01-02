package me.lesh.chatter.ui.inbox

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.OutgoingWhisper
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.chat.MessageRow
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import me.lesh.chatter.ui.texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A whisper conversation, and the message on the user card, with TalkBack and with a keyboard. */
@RunWith(AndroidJUnit4::class)
class WhisperWithoutTouchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private val opened = mutableListOf<String>()
    private val opener = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @Test
    fun everyWhisperSaysWhoWroteIt() {
        val emote = Segment.EmoteSeg(Emote("Kappa", "1", "https://example.com/kappa.png", EmoteProvider.Twitch))
        val whispers = listOf(
            whisper("theirs", "Hello"),
            whisper("theirs again", "Are you there?"),
            whisper("emote", "Kappa"),
            whisper("mine", "I am", outgoing = true),
        )
        val sending = OutgoingWhisper("sending", "me", "mila", null, "On its way", timestamp = NOW + 10, refusal = null)
        val refused = OutgoingWhisper("refused", "me", "mila", null, "Never arrived", timestamp = NOW + 11, refusal = "Refused")
        val you = app.getString(R.string.inbox_you)
        conversation(whispers, listOf(sending, refused), mapOf("emote" to drawn(emote))) {
            val said = screenReaderStops().filter { SemanticsActions.OnLongClick in it.config }.map { it.said }
            assertEquals(
                listOf(
                    "Mila: Hello",
                    "Mila: Are you there?",
                    "Mila: Kappa, Kappa",
                    "$you: I am",
                    "$you: On its way, ${app.getString(R.string.whisper_sending)}",
                    "$you: Never arrived, ${app.getString(R.string.whisper_not_sent)}",
                ),
                said.sortedBy { line -> SAID_IN_ORDER.indexOfFirst { it in line } },
            )
        }
    }

    @Test
    fun everyLinkInAWhisperOpensInTalkBack() = withLinks {
        links().forEach { it.click() }
        assertEquals(listOf(FIRST, SECOND), opened)
    }

    @Test
    fun everyLinkInAWhisperOpensWithTheKeyboard() = withLinks(::openLinksWithTheKeyboard)

    @Test
    fun everyLinkOnTheUserCardOpensInTalkBack() = showing({ MessageOnTheCard() }) {
        links().forEach { it.click() }
        assertEquals(listOf(FIRST, SECOND), opened)
    }

    @Test
    fun everyLinkOnTheUserCardOpensWithTheKeyboard() = showing({ MessageOnTheCard() }, ::openLinksWithTheKeyboard)

    /** With whispers selected a tap anywhere selects, on a link too. */
    @Test
    fun aLinkIsNoStopOfItsOwnWhileSelecting() = withLinks {
        val row = whisperRow()
        instrumentation.runOnMainSync { row.config[SemanticsActions.OnLongClick].action!!() }
        SystemClock.sleep(SETTLED_MS)
        assertEquals(emptyList<String>(), links().map { it.said })
        whisperRow().click()
        assertEquals("The links are back", 2, links().size)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aFingerOpensALinkOnceAndHoldsItToSelect() = withLinks {
        val at = firstLetterOf("example.com/tickets")
        touch(at, forMs = 50)
        assertEquals(listOf(FIRST), opened)
        touch(at, forMs = 1_500)
        assertEquals("The hold opened the link", listOf(FIRST), opened)
        assertTrue("The hold did not select", screenReaderStops().any { it.said == app.getString(R.string.action_copy) })
    }

    private fun openLinksWithTheKeyboard() {
        val reached = mutableListOf<String>()
        repeat(8) {
            press(KeyEvent.KEYCODE_TAB)
            val link = screenReaderStops().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true && it.isLink } ?: return@repeat
            if (link.said !in reached) {
                reached += link.said
                press(KeyEvent.KEYCODE_ENTER)
            }
        }
        assertEquals(listOf(FIRST, SECOND), opened)
    }

    private fun withLinks(test: () -> Unit) {
        val whisper = whisper("links", LINKS.joinToString("") { if (it is Segment.Link) it.text else (it as Segment.Text).text })
        conversation(listOf(whisper), drawn = mapOf(whisper.id to drawn(*LINKS.toTypedArray())), test = test)
    }

    private fun conversation(
        whispers: List<InboxWhisper>,
        unsent: List<OutgoingWhisper> = emptyList(),
        drawn: Map<String, DrawnWhisper> = emptyMap(),
        test: () -> Unit,
    ) = showing({
        CompositionLocalProvider(LocalUriHandler provides opener) {
            PlainWhisperChat((whispers + unsent.map { it.asInboxWhisper() }).sortedByDescending { it.timestamp }, unsent, drawn)
        }
    }, test)

    /** The tapped message as the user card shows it. */
    @Composable
    private fun MessageOnTheCard() {
        val context = LocalContext.current
        CompositionLocalProvider(LocalUriHandler provides opener) {
            SelectionContainer {
                MessageRow(
                    ChatItem("1", "channel", MessageKind.Chat, NOW, login = "mila", displayName = "Mila", text = "links", body = MessageBody.of(LINKS, emptyList())),
                    rememberChatStyle(Settings(), emptyMap()),
                    remember { ImageLoader(context) },
                    onGesture = null,
                    selectable = true,
                )
            }
        }
    }

    private fun whisper(id: String, text: String, outgoing: Boolean = false) =
        InboxWhisper(id, "mila", displayName = "Mila", text = text, timestamp = NOW + SAID_IN_ORDER.indexOf(text), outgoing = outgoing)

    private fun drawn(vararg segments: Segment) = DrawnWhisper("", emotes = null, outgoing = false, segments = segments.toList())

    private fun whisperRow() = screenReaderStops().single { SemanticsActions.OnLongClick in it.config }

    private val SemanticsNode.isLink get() = SemanticsActions.OnClick in config && said.startsWith("example.com")

    private fun links() = screenReaderStops().filter { it.isLink }

    private fun firstLetterOf(link: String): Offset {
        val text = texts().single { link in it.config[SemanticsProperties.Text].joinToString() }
        val layout = mutableListOf<TextLayoutResult>()
        instrumentation.runOnMainSync { text.config[SemanticsActions.GetTextLayoutResult].action!!(layout) }
        return text.positionInWindow + layout.single().let { it.getBoundingBox(it.layoutInput.text.indexOf(link)).center }
    }

    private fun press(key: Int) {
        instrumentation.sendKeyDownUpSync(key)
        SystemClock.sleep(SETTLED_MS)
    }

    private fun touch(at: Offset, forMs: Long) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
            if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(forMs)
        }
        SystemClock.sleep(SETTLED_MS)
    }

    private companion object {
        const val FIRST = "https://example.com/tickets"
        const val SECOND = "https://example.com/a-page-whose-address-goes-on-into-the-next-line-of-the-bubble"
        const val NOW = 1_764_000_000_000L
        const val SETTLED_MS = 700L

        val LINKS = listOf(
            Segment.Text("see "),
            Segment.Link("example.com/tickets", FIRST),
            Segment.Text(" or "),
            Segment.Link(SECOND.removePrefix("https://"), SECOND),
        )
        val SAID_IN_ORDER = listOf("Hello", "Are you there?", "Kappa", "I am", "On its way", "Never arrived")
    }
}

/** A conversation with Mila in which only the messages matter, the newest first. */
@Composable
internal fun PlainWhisperChat(
    messages: List<InboxWhisper>,
    unsent: List<OutgoingWhisper> = emptyList(),
    drawn: Map<String, DrawnWhisper> = emptyMap(),
    onRetry: (String) -> Unit = {},
    onDeleteUnsent: (String) -> Unit = {},
    input: @Composable (Color) -> Unit = {},
) {
    val context = LocalContext.current
    WhisperChat(
        name = "Mila",
        ownName = "Me",
        nameColor = Color.Red,
        pictureUrl = null,
        imageLoader = remember { ImageLoader(context) },
        messages = messages,
        unsent = unsent,
        drawn = drawn,
        style = rememberChatStyle(Settings(), emptyMap()),
        snackbar = remember { SnackbarHostState() },
        jumpTo = null,
        onJumped = {},
        onBack = {},
        onOpenUser = {},
        onDelete = {},
        onRetry = onRetry,
        onDeleteUnsent = onDeleteUnsent,
        input = input,
    )
}
