package me.lesh.chatter.ui.channels

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What a screen reader says about the news of a channel tab, which others see as a dot or a count. */
@RunWith(AndroidJUnit4::class)
class ChannelTabNewsTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private var withNews by mutableStateOf(emptySet<String>())
    private var mentions by mutableStateOf(emptyMap<String, Int>())

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun aTabSaysWhatIsNewInIt() = showing({
        val context = LocalContext.current
        ChannelTabBar(
            pages = listOf("northlight", "coffeecat"),
            groups = emptyMap(),
            active = "northlight",
            info = emptyMap(),
            unread = mentions,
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
    }) {
        assertEquals("nothing new", listOf("coffeecat", null), tab("coffeecat"))

        withNews = setOf("northlight", "coffeecat")
        SystemClock.sleep(500)
        assertEquals(listOf("coffeecat", app.getString(R.string.more_messages)), tab("coffeecat"))
        assertEquals("the one being read", listOf("northlight", app.getString(R.string.role_moderator)), tab("northlight"))

        mentions = mapOf("coffeecat" to 3)
        SystemClock.sleep(500)
        assertEquals(listOf("coffeecat", app.resources.getQuantityString(R.plurals.unread_mentions, 3, "3")), tab("coffeecat"))
    }

    private fun tab(name: String): List<String?> = screenReaderStops().single { name in it.said }
        .let { listOf(it.said, it.config.getOrNull(SemanticsProperties.StateDescription)) }
}
