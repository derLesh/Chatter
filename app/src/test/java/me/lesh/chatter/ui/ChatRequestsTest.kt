package me.lesh.chatter.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Asking for a chat from the inbox, a notification, a shortcut or a link. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRequestsTest {
    private val page = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<MessageJump?>(null)
    private val told = mutableListOf<UiMessage>()
    private lateinit var channels: ChannelRepository

    private fun stored(vararg pages: String) = MemoryStore(preferencesOf(stringPreferencesKey("channels") to pages.joinToString(",")))

    private fun TestScope.watch(store: DataStore<Preferences>): ChannelActions {
        val here = TestScope(UnconfinedTestDispatcher(testScheduler)).backgroundScope
        channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, here)
        here.launch { dropUnopenable(page, message, channels, told::add) }
        return ChannelActions(
            scope = here,
            channels = channels,
            account = { null },
            mayHaveNotifiedLive = { true },
            open = { page.value = it },
            endSearch = {},
            offerUndo = {},
            tell = { told += it },
        )
    }

    private fun openMessage(channel: String) {
        message.value = MessageJump(channel, "id")
        page.value = channel
    }

    @Test
    fun aRemovedChannelIsNotOpenedLater() = runTest {
        watch(stored("xqc"))
        openMessage("forsen")
        assertNull(page.value)
        assertNull(message.value)
        assertEquals(listOf(notInList("forsen")), told)
    }

    @Test
    fun askingAgainSaysItAgain() = runTest {
        watch(stored("xqc"))
        openMessage("forsen")
        openMessage("forsen")
        assertEquals(2, told.size)
    }

    @Test
    fun anOpenChannelWaitsForTheChatToShowIt() = runTest {
        watch(stored("xqc", "forsen"))
        openMessage("forsen")
        assertEquals("forsen", page.value)
        assertEquals(MessageJump("forsen", "id"), message.value)
        assertEquals(emptyList<UiMessage>(), told)
    }

    @Test
    fun aChannelRemovedWhileItsRequestWaitsIsForgottenQuietly() = runTest {
        watch(stored("xqc", "forsen"))
        openMessage("forsen")
        channels.remove("forsen")
        assertNull(page.value)
        assertNull(message.value)
        assertEquals(emptyList<UiMessage>(), told)
    }

    @Test
    fun theMessageOfAnotherRequestStays() = runTest {
        watch(stored("xqc"))
        message.value = MessageJump("xqc", "id")
        page.value = "forsen"
        assertEquals(MessageJump("xqc", "id"), message.value)
    }

    @Test
    fun aRequestWaitsWhileTheChannelsAreStillRead() = runTest {
        val stored = stored("xqc", "forsen")
        val read = CompletableDeferred<Unit>()
        watch(
            object : DataStore<Preferences> by stored {
                override val data = flow {
                    read.await()
                    emitAll(stored.data)
                }
            },
        )
        openMessage("forsen")
        assertEquals(emptyList<String>(), channels.pages.value)
        assertEquals("forsen", page.value)

        read.complete(Unit)
        assertEquals("forsen", page.value)
        assertEquals(emptyList<UiMessage>(), told)
    }

    @Test
    fun aRequestForARemovedChannelIsDroppedOnceTheChannelsAreRead() = runTest {
        val stored = stored("xqc")
        val read = CompletableDeferred<Unit>()
        watch(
            object : DataStore<Preferences> by stored {
                override val data = flow {
                    read.await()
                    emitAll(stored.data)
                }
            },
        )
        openMessage("forsen")
        read.complete(Unit)
        assertNull(page.value)
        assertEquals(listOf(notInList("forsen")), told)
    }

    @Test
    fun whatWasJustAddedOpens() = runTest {
        val actions = watch(stored("xqc"))
        actions.add("forsen")
        assertEquals("forsen", page.value)

        page.value = null
        actions.openLive("lirik")
        assertEquals("lirik", page.value)

        page.value = null
        actions.saveGroup(null, "both", listOf("xqc", "forsen"))
        assertEquals(channels.groups.value.keys.single(), page.value)
        assertEquals(emptyList<UiMessage>(), told)
    }

    @Test
    fun aChannelPutBackOpens() = runTest {
        val actions = watch(stored("xqc", "forsen"))
        val removed = channels.remove("forsen")!!
        actions.undo(Removal("Forsen", removed))
        assertEquals("forsen", page.value)
        assertEquals(emptyList<UiMessage>(), told)
    }
}
