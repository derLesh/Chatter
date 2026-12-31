package me.lesh.chatter.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.auth.EndedLogin
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.OutgoingWhisper
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.settings.ChannelOrder
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.channels.ManageChannelsPage
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.inbox.WhisperChat
import me.lesh.chatter.ui.mod.UnbanRequestsPage
import me.lesh.chatter.ui.settings.EndedLoginCard
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The buttons of a row say whose row it is: a screen reader stops at each of them on its own. */
@RunWith(AndroidJUnit4::class)
class RowButtonsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun theAnswersToAnUnbanRequestNameTheChatter() {
        val requests = listOf("Northlight", "Coffeecat").map { UnbanRequest(it, it, it.lowercase(), it, "Sorry", askedAt = 0) }
        showing({ UnbanRequestsPage("Example", requests, loading = false, allowed = true, onAnswer = { _, _, _ -> }, onBack = {}) }) {
            assertEquals("Deny and Unban", listOf(2, 2), requests.map { request -> buttonsSaying(request.name).size })
        }
    }

    @Test
    fun theButtonsOfAChannelNameIt() {
        val group = ChannelGroup("1", "Friends", listOf("northlight"))
        var muted by mutableStateOf(emptySet<String>())
        showing({
            val context = LocalContext.current
            Column {
                ManageChannelsPage(
                    pages = listOf("northlight", "coffeecat", group.key),
                    order = ChannelOrder.Own,
                    groups = mapOf(group.key to group),
                    info = emptyMap(),
                    muted = muted,
                    hiddenUnread = emptySet(),
                    imageLoader = remember { ImageLoader(context) },
                    onMove = { _, _ -> },
                    onNotify = { channel, notify -> muted = if (notify) muted - channel else muted + channel },
                    onNotificationSettings = {},
                    onUnreadVisible = { _, _ -> },
                    onRename = {},
                    onRemove = {},
                    onAdd = {},
                    onCombine = {},
                    onEditGroup = {},
                )
            }
        }) {
            assertEquals("The bell and the options", listOf(2, 2), listOf("northlight", "coffeecat").map { buttonsSaying(it).size })
            assertEquals("A combined chat has only options", 1, buttonsSaying("Friends").size)

            val bells = { buttons().mapNotNull { it.config.getOrNull(SemanticsProperties.ToggleableState) } }
            assertEquals(listOf(ToggleableState.On, ToggleableState.On), bells())
            buttonsSaying("coffeecat").first().click()
            assertEquals(setOf("coffeecat"), muted)
            assertEquals(listOf(ToggleableState.On, ToggleableState.Off), bells())
        }
    }

    @Test
    fun aChannelIsMovedWithoutDragging() {
        val group = ChannelGroup("1", "Friends", listOf("northlight"))
        var pages by mutableStateOf(listOf("northlight", "coffeecat", group.key))
        showing({
            val context = LocalContext.current
            Column {
                ManageChannelsPage(
                    pages = pages,
                    order = ChannelOrder.Own,
                    groups = mapOf(group.key to group),
                    info = emptyMap(),
                    muted = emptySet(),
                    hiddenUnread = emptySet(),
                    imageLoader = remember { ImageLoader(context) },
                    onMove = { page, by -> pages = (pages - page).toMutableList().apply { add(pages.indexOf(page) + by, page) } },
                    onNotify = { _, _ -> },
                    onNotificationSettings = {},
                    onUnreadVisible = { _, _ -> },
                    onRename = {},
                    onRemove = {},
                    onAdd = {},
                    onCombine = {},
                    onEditGroup = {},
                )
            }
        }) {
            val up = context.getString(R.string.move_up)
            val down = context.getString(R.string.move_down)
            fun handles() = screenReaderStops().filter { SemanticsActions.CustomActions in it.config }
            fun SemanticsNode.actions() = config[SemanticsActions.CustomActions].map { it.label }

            assertEquals(listOf("northlight", "coffeecat", "Friends").map { context.getString(R.string.reorder_channel_named, it) }, handles().map { it.said })
            assertEquals(listOf(listOf(down), listOf(up, down), listOf(up)), handles().map { it.actions() })

            val coffeecat = handles()[1]
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                coffeecat.config[SemanticsActions.CustomActions].single { it.label == up }.action()
            }
            SystemClock.sleep(1_000)
            assertEquals(listOf("coffeecat", "northlight", group.key), pages)
            assertEquals("The focus of the screen reader goes along", coffeecat.id, handles().first().id)
        }
    }

    @Test
    fun theButtonsOfAnEndedLoginNameTheAccount() = showing({
        val context = LocalContext.current
        EndedLoginCard(EndedLogin("northlight", "1", "Northlight"), remember { ImageLoader(context) }, onLogIn = {}, onRemove = {})
    }) {
        assertEquals("Log in again and Remove", 2, buttonsSaying("Northlight").size)
    }

    @Test
    fun theButtonsOfAnUnsentWhisperSayWhichOne() {
        val unsent = listOf("Good night", "See you").map { OutgoingWhisper(it, "me", "mila", null, it, timestamp = 0, refusal = "Refused") }
        val done = mutableListOf<String>()
        showing({
            val context = LocalContext.current
            WhisperChat(
                name = "Mila",
                ownName = "Me",
                nameColor = Color.Red,
                pictureUrl = null,
                imageLoader = remember { ImageLoader(context) },
                messages = unsent.reversed().map { it.asInboxWhisper() },
                unsent = unsent,
                drawn = emptyMap(),
                style = rememberChatStyle(Settings(), emptyMap()),
                snackbar = remember { SnackbarHostState() },
                jumpTo = null,
                onJumped = {},
                onBack = {},
                onOpenUser = {},
                onDelete = {},
                onRetry = { done += "again $it" },
                onDeleteUnsent = { done += "delete $it" },
                input = {},
            )
        }) {
            assertEquals("The whisper itself, Delete and Try again", listOf(3, 3), unsent.map { whisper -> buttonsSaying(whisper.text).size })
            buttonsSaying("See you").forEach { it.click() }
            assertEquals(listOf("delete See you", "again See you"), done)
        }
    }

    private fun buttonsSaying(name: String): List<SemanticsNode> = buttons().filter { name in it.said }
}
