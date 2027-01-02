package me.lesh.chatter.ui.channels

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** What the channel tabs and the channel list show by color alone, a screen reader has to say. */
@RunWith(AndroidJUnit4::class)
class ChannelBarStateTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Test
    fun aTabSaysThatItsChannelIsLive() {
        val group = ChannelGroup("1", "Friends", listOf("northlight", "coffeecat"))
        showing({
            Tabs(
                pages = listOf("northlight", "coffeecat", group.key),
                groups = mapOf(group.key to group),
                info = mapOf("northlight" to ChannelInfo("northlight", isLive = true, viewers = 5_000)),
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
    fun aTabSaysWhatIsNewInIt() {
        var withNews by mutableStateOf(emptySet<String>())
        var mentions by mutableStateOf(emptyMap<String, Int>())
        showing({ Tabs(listOf("northlight", "coffeecat"), unread = mentions, withNews = withNews) }) {
            assertEquals("nothing new", listOf("coffeecat", null), tab("coffeecat"))

            withNews = setOf("northlight", "coffeecat")
            SystemClock.sleep(500)
            assertEquals(listOf("coffeecat", app.getString(R.string.more_messages)), tab("coffeecat"))
            assertEquals("the one being read", listOf("northlight", app.getString(R.string.role_moderator)), tab("northlight"))

            mentions = mapOf("coffeecat" to 3)
            SystemClock.sleep(500)
            assertEquals(listOf("coffeecat", app.resources.getQuantityString(R.plurals.unread_mentions, 3, "3")), tab("coffeecat"))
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

    /** The first of [pages] is the one being read. */
    @Composable
    private fun Tabs(
        pages: List<String>,
        groups: Map<String, ChannelGroup> = emptyMap(),
        info: Map<String, ChannelInfo> = emptyMap(),
        unread: Map<String, Int> = emptyMap(),
        withNews: Set<String> = emptySet(),
    ) {
        val context = LocalContext.current
        ChannelTabBar(
            pages = pages,
            groups = groups,
            active = pages.first(),
            info = info,
            unread = unread,
            withNews = withNews,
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
    }

    private fun tab(name: String): List<String?> = button(name).let { listOf(it.said, it.state) }

    private fun button(name: String) = buttons().last { button -> button.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } }

    private val SemanticsNode.state get() = config.getOrNull(SemanticsProperties.StateDescription)

    private val SemanticsNode.selected get() = config.getOrNull(SemanticsProperties.Selected)
}
