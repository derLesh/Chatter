package me.lesh.chatter.ui.channels

import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the channel tabs and the channel list show by color alone, a screen reader has to say. */
@RunWith(AndroidJUnit4::class)
class ChannelBarStateTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aTabSaysThatItsChannelIsLive() {
        val group = ChannelGroup("1", "Friends", listOf("northlight", "coffeecat"))
        showing({
            val context = LocalContext.current
            ChannelTabBar(
                pages = listOf("northlight", "coffeecat", group.key),
                groups = mapOf(group.key to group),
                active = "northlight",
                info = mapOf("northlight" to ChannelInfo("northlight", isLive = true, viewers = 5_000)),
                unread = emptyMap(),
                withNews = emptySet(),
                roomState = null,
                role = ChatRole.Moderator,
                sharedWith = null,
                connection = ConnectionState.Connected,
                showUnread = true,
                hiddenUnread = emptySet(),
                reading = { emptyList() },
                imageLoader = remember { ImageLoader(context) },
                onSelect = {},
                onAdd = {},
                onCombine = {},
                onEditGroup = {},
                onRemove = {},
                onRename = {},
                onMove = null,
                onMenuOpen = {},
                onOpenChannel = {},
                onInbox = null,
                inboxUnread = 0,
                onSettings = {},
            )
        }) {
            val moderator = app.getString(R.string.role_moderator)
            val live = app.getString(R.string.live)
            assertEquals("$moderator, $live", button("northlight").state)
            assertEquals(null, button("coffeecat").state)
            assertEquals(app.resources.getQuantityString(R.plurals.combined_chat_live, 1, 1), button("Friends").state)
        }
    }

    @Test
    fun theChannelListSaysWhichChatIsOpen() = showing({
        val context = LocalContext.current
        ChannelTopBar(
            pages = listOf("northlight", "coffeecat"),
            groups = emptyMap(),
            active = "coffeecat",
            info = emptyMap(),
            unread = emptyMap(),
            withNews = emptySet(),
            unreadMessages = MutableStateFlow(emptyMap()),
            roomState = null,
            roleBadge = null,
            sharedWith = null,
            connection = ConnectionState.Connected,
            showUnread = true,
            hiddenUnread = emptySet(),
            reading = { emptyList() },
            imageLoader = remember { ImageLoader(context) },
            onSelect = {},
            onAdd = {},
            onCombine = {},
            onEditGroup = {},
            onRemove = {},
            onRename = {},
            onMove = null,
            onMenuOpen = {},
            onOpenChannel = {},
            onInbox = null,
            inboxUnread = 0,
            onSettings = {},
        )
    }) {
        button("coffeecat").click()
        // The title, still there under the list, comes before its rows.
        assertEquals(true, button("coffeecat").selected)
        assertEquals("not \"not selected\" on every other", null, button("northlight").selected)
    }

    private fun button(name: String) = buttons().last { button -> button.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } }

    private val SemanticsNode.state get() = config.getOrNull(SemanticsProperties.StateDescription)

    private val SemanticsNode.selected get() = config.getOrNull(SemanticsProperties.Selected)
}
