package me.lesh.chatter.ui.chat

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.ui.inWindow
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.semanticsNodes
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.ui.waitFor
import org.junit.Assert.assertEquals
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

    private val pictures = listOf(R.string.input_pick_picture, R.string.input_camera)

    /** What was tapped, one of [entries], or 0 for the tabs. */
    private val tapped = mutableListOf<Int>()

    @Test
    fun uprightEveryEntryTakesATap() = assertAllTapped(heightDp = 780)

    @Test
    fun onItsSideEveryEntryTakesATap() = assertAllTapped(heightDp = 340)

    @Test
    fun inASmallSplitScreenEveryEntryTakesATap() = assertAllTapped(heightDp = 260)

    @Test
    fun whileWritingEveryEntryLeftTakesATap() = assertAllTapped(heightDp = 780, DRAFT, entries - pictures)

    @Test
    fun whileWritingOnItsSideEveryEntryLeftTakesATap() = assertAllTapped(heightDp = 340, DRAFT, entries - pictures)

    @Test
    fun whileWritingNothingOffersToReplaceTheText() = inWindow { activity ->
        show(activity, heightDp = 780, fontScale = 1f, reply = false, DRAFT)
        activity.tap(checkNotNull(activity.settledNode { it.says(R.string.input_menu) }).boundsInWindow.center)
        checkNotNull(activity.settledNode { it.says(R.string.send_later) })
        val replacing = pictures + R.string.recently_sent + R.string.saved_title
        assertEquals(emptyList<Int>(), replacing.filter { entry -> activity.node { it.says(entry) } != null })
    }

    private fun assertAllTapped(heightDp: Int, draft: String = "", entries: List<Int> = this.entries) = inWindow { activity ->
        val missed = mutableListOf<String>()
        for (fontScale in listOf(1f, 2f)) for (reply in listOf(false, true)) {
            show(activity, heightDp, fontScale, reply, draft)
            val reached = entries.filter { activity.tapInMenu(it) }
            if (reached != entries) missed += "font $fontScale, reply $reply: only ${reached.size} of ${entries.size}"
        }
        assertEquals(emptyList<String>(), missed)
    }

    /** The input below tabs, as in the chat, in the top [heightDp] of the screen. */
    private fun show(activity: MainActivity, heightDp: Int, fontScale: Float, reply: Boolean, draft: String) {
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
                                        value = TextFieldValue(draft),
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
                                        sendLater = sendLater,
                                        saved = SavedTexts(emptyList(), emptyList(), onEdit = {}),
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
        waitFor { activity.node { it.says(R.string.input_menu) } != null }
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
        waitFor {
            SystemClock.sleep(FRAME_MS * 3)
            val now = node(which)?.let { it.positionInWindow to it.boundsInWindow }
            (now != null && now == last).also { last = now }
        }
        return node(which)
    }

    private fun MainActivity.node(which: (SemanticsNode) -> Boolean): SemanticsNode? =
        onMain { findViewById<View>(android.R.id.content).semanticsNodes().lastOrNull(which) }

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

    private val answered = chatMessage(1)

    private val sendLater = SendLater(
        page = null,
        waiting = emptyList(),
        leftBehind = emptyList(),
        plannedTime = null,
        onPlanTime = {},
        onSendPlanned = { true },
        onTakeBack = {},
        onDrop = {},
    )

    private companion object {
        const val FRAME_MS = 16L
        const val DRAFT = "half a mess"
    }
}
