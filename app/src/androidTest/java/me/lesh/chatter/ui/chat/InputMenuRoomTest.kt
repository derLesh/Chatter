package me.lesh.chatter.ui.chat

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Whether a finger gets to every entry of a mod's input menu, however little room there is above the input. */
@RunWith(AndroidJUnit4::class)
class InputMenuRoomTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val entries = listOf(
        R.string.input_pick_picture,
        R.string.input_camera,
        R.string.chat_search_title,
        R.string.mod_activity_menu,
        R.string.chatters_title,
        R.string.unban_requests_title,
    )

    /** What was tapped, one of [entries], or 0 for the tabs. */
    private val tapped = mutableListOf<Int>()

    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun uprightEveryEntryTakesATap() = assertAllTapped(heightDp = 780)

    @Test
    fun onItsSideEveryEntryTakesATap() = assertAllTapped(heightDp = 340)

    @Test
    fun inASmallSplitScreenEveryEntryTakesATap() = assertAllTapped(heightDp = 260)

    private fun assertAllTapped(heightDp: Int) {
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            val missed = mutableListOf<String>()
            for (fontScale in listOf(1f, 2f)) for (reply in listOf(false, true)) {
                show(activity, heightDp, fontScale, reply)
                val reached = entries.filter { activity.tapInMenu(it) }
                if (reached != entries) missed += "font $fontScale, reply $reply: only ${reached.size} of ${entries.size}"
            }
            assertEquals(emptyList<String>(), missed)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            // The benchmark runner waits 45 seconds for nothing while this one is still closing.
            waitUntil { activity.isDestroyed }
        }
    }

    /** The input below tabs, as in the chat, in the top [heightDp] of the screen. */
    private fun show(activity: MainActivity, heightDp: Int, fontScale: Float, reply: Boolean) {
        val imageLoader = ImageLoader(activity)
        val note = { entry: Int -> { tapped += entry } }
        instrumentation.runOnMainSync {
            activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    ChatterTheme {
                        key(fontScale, reply) {
                            Scaffold(
                                modifier = Modifier.height(heightDp.dp),
                                contentWindowInsets = WindowInsets(0),
                                topBar = { Box(Modifier.fillMaxWidth().height(48.dp).clickable(onClick = note(0))) },
                            ) { padding ->
                                Box(Modifier.fillMaxSize().padding(padding)) {
                                    InputBar(
                                        value = TextFieldValue(""),
                                        onValueChange = {},
                                        enabled = true,
                                        replyTo = if (reply) answered else null,
                                        suggestions = emptyList(),
                                        imageLoader = imageLoader,
                                        onSuggestion = {},
                                        onCancelReply = {},
                                        emotePicker = null,
                                        onSend = {},
                                        recentlySent = { emptyList() },
                                        onReuseSent = {},
                                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                                        chatModes = RoomState(),
                                        onPickPicture = note(R.string.input_pick_picture),
                                        onTakePhoto = note(R.string.input_camera),
                                        onSearch = note(R.string.chat_search_title),
                                        onModActivity = note(R.string.mod_activity_menu),
                                        onChatters = note(R.string.chatters_title),
                                        onUnbanRequests = note(R.string.unban_requests_title),
                                        suggestionsOverChat = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        waitUntil { activity.node { it.says(R.string.input_menu) } != null }
    }

    private fun MainActivity.tapInMenu(entry: Int): Boolean {
        tapped.clear()
        val dots = checkNotNull(settledNode { it.says(R.string.input_menu) || it.says(R.string.input_menu_close) })
        if (node { it.says(R.string.input_menu) } != null) tap(dots.boundsInWindow.center)
        val label = checkNotNull(settledNode { it.says(entry) })
        node { it.config.contains(SemanticsActions.ScrollBy) && it.holds(entry) }?.let { menu ->
            val by = label.positionInWindow.y + label.size.height / 2 - menu.boundsInWindow.center.y
            instrumentation.runOnMainSync { menu.config[SemanticsActions.ScrollBy].action?.invoke(0f, by) }
        }
        val at = checkNotNull(settledNode { it.says(entry) })
        tap(at.positionInWindow + Offset(at.size.width / 2f, at.size.height / 2f))
        return tapped == listOf(entry)
    }

    /** The node once it has stopped moving. */
    private fun MainActivity.settledNode(which: (SemanticsNode) -> Boolean): SemanticsNode? {
        var last: Pair<Offset, Rect>? = null
        waitUntil {
            SystemClock.sleep(FRAME_MS * 3)
            val now = node(which)?.let { it.positionInWindow to it.boundsInWindow }
            (now != null && now == last).also { last = now }
        }
        return node(which)
    }

    private fun MainActivity.node(which: (SemanticsNode) -> Boolean): SemanticsNode? {
        var found: SemanticsNode? = null
        instrumentation.runOnMainSync {
            found = findViewById<View>(android.R.id.content).composeRoot()?.semanticsOwner
                ?.getAllSemanticsNodes(mergingEnabled = false)?.lastOrNull(which)
        }
        return found
    }

    private fun SemanticsNode.says(text: Int): Boolean {
        val wanted = instrumentation.targetContext.getString(text)
        return config.getOrNull(SemanticsProperties.Text)?.any { it.text == wanted } == true ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == wanted } == true
    }

    private fun SemanticsNode.holds(text: Int): Boolean = says(text) || children.any { it.holds(text) }

    private fun MainActivity.tap(at: Offset) {
        val downAt = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            instrumentation.runOnMainSync { dispatchTouchEvent(event) }
            event.recycle()
            SystemClock.sleep(FRAME_MS * 3)
        }
    }

    private fun View.composeRoot(): RootForTest? = when (this) {
        is RootForTest -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).composeRoot() }
        else -> null
    }

    private fun waitUntil(done: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + WAIT_MS
        while (!done() && SystemClock.uptimeMillis() < until) SystemClock.sleep(FRAME_MS)
    }

    private val answered = ChatItem(
        id = "1",
        channel = "channel",
        kind = MessageKind.Chat,
        timestamp = 1_790_000_000_000L,
        login = "chatter",
        displayName = "Chatter",
        text = "a message",
    )

    private companion object {
        const val FRAME_MS = 16L
        const val WAIT_MS = 5_000L
    }
}
