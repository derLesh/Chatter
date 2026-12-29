package me.lesh.chatter.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.chat.Raid
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing the channel list, and what the chat window does about it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelActionsTest {
    private val opened = mutableListOf<String>()
    private val searchesEnded = mutableListOf<String>()
    private val removals = mutableListOf<Removal>()
    private val told = mutableListOf<Int>()
    private var account: Account? = null
    private lateinit var channels: ChannelRepository

    private fun stored(vararg pages: String) = MemoryStore(preferencesOf(stringPreferencesKey("channels") to pages.joinToString(",")))

    private fun TestScope.actions(vararg pages: String) = actions(stored(*pages))

    /** Without a login, so nothing here asks Twitch. */
    private fun TestScope.actions(store: DataStore<Preferences>): ChannelActions {
        val here = TestScope(UnconfinedTestDispatcher(testScheduler)).backgroundScope
        channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, here)
        return ChannelActions(
            scope = here,
            channels = channels,
            account = { account },
            mayHaveNotifiedLive = { it == "lirik" },
            open = opened::add,
            endSearch = searchesEnded::add,
            offerUndo = removals::add,
            tell = { told += it.text },
        )
    }

    @Test
    fun anAddedChannelOpens() = runTest {
        actions("xqc").add(" #Forsen ")
        assertEquals(listOf("xqc", "forsen"), channels.channels.value)
        assertEquals(listOf("forsen"), opened)
    }

    @Test
    fun onlyAChannelPickedFromTheSearchBringsItsIdNameAndPicture() = runTest {
        val actions = actions("xqc")
        actions.add("forsen", HelixChannelSearch("22484632", "forsen", "Forsen", thumbnailUrl = "https://picture"))
        actions.add("lirik")
        assertEquals(ChannelInfo("forsen", "22484632", "Forsen", "https://picture"), channels.info.value["forsen"])
        assertEquals(null, channels.idOf("lirik"))
    }

    @Test
    fun saysWhyAChannelWasNotAdded() = runTest {
        actions("xqc").add("not a channel")
        assertEquals(listOf(R.string.error_invalid_channel), told)

        told.clear()
        actions(*Array(ChannelRepository.MAX_PAGES) { "channel$it" }).add("forsen")
        assertEquals(listOf(R.string.list_full), told)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aRemovedChannelEndsItsSearchAndCanBeTakenBack() = runTest {
        val actions = actions("xqc", "forsen", "lirik")
        actions.rename("forsen", "Forsen!")
        actions.remove("forsen")
        assertEquals(listOf("xqc", "lirik"), channels.channels.value)
        assertEquals(listOf("forsen"), searchesEnded)

        actions.undo(removals.single())
        assertEquals(listOf("xqc", "forsen", "lirik"), channels.channels.value)
        assertEquals("Forsen!", channels.customNames.value["forsen"])
        assertEquals(listOf("forsen"), opened)
    }

    @Test
    fun onlyANewCombinedChatOpens() = runTest {
        val actions = actions("xqc", "forsen", "lirik")
        actions.saveGroup(null, "Both", listOf("xqc", "forsen"))
        val key = opened.single()
        assertTrue(ChannelGroup.isKey(key))

        actions.saveGroup(key, "Both", listOf("xqc", "lirik"))
        assertEquals(listOf("xqc", "lirik"), channels.groups.value.getValue(key).channels)
        assertEquals(listOf(key), opened)
    }

    @Test
    fun saysWhenThereIsNoRoomForACombinedChat() = runTest {
        actions(*Array(ChannelRepository.MAX_PAGES) { "channel$it" }).saveGroup(null, "Both", listOf("channel1", "channel2"))
        assertEquals(listOf(R.string.list_full), told)
        assertEquals(emptyList<String>(), opened)
    }

    private fun raidTo(target: String) = Raid(channel = "xqc", target = target, targetName = target, at = 0)

    @Test
    fun goingAlongWithARaidAddsTheChannelAndKeepsTheOneLeft() = runTest {
        var went = 0
        actions("xqc", "forsen").goAlong(raidTo("lirik")) { went++ }
        assertEquals(listOf("xqc", "forsen", "lirik"), channels.channels.value)
        assertEquals(listOf("lirik"), opened)
        assertEquals(1, went)
    }

    @Test
    fun goingAlongToAnOpenChannelOnlySwitches() = runTest {
        var went = 0
        actions("xqc", "forsen").goAlong(raidTo("forsen")) { went++ }
        assertEquals(listOf("xqc", "forsen"), channels.channels.value)
        assertEquals(listOf("forsen"), opened)
        assertEquals(1, went)
    }

    @Test
    fun aRaidWithoutRoomForItsChannelStaysOnOffer() = runTest {
        var went = 0
        actions(*Array(ChannelRepository.MAX_PAGES) { "channel$it" }).goAlong(raidTo("lirik")) { went++ }
        assertEquals(listOf(R.string.list_full), told)
        assertEquals(emptyList<String>(), opened)
        assertEquals(0, went)
    }

    /** Any app can start Chatter with a channel to open. */
    @Test
    fun onlyAChannelChatterNotifiedAboutIsAddedFromOutside() = runTest {
        val actions = actions("xqc")
        actions.openLive("xqc")
        actions.openLive("somebody")
        actions.openLive("lirik")
        assertEquals(listOf("xqc", "lirik"), opened)
        assertEquals(listOf("xqc", "lirik"), channels.channels.value)
    }

    /** Tapping a live notification can start the app. */
    @Test
    fun aLiveChannelTappedBeforeTheListIsReadOpensOnceItIs() = runTest {
        val saved = stored("xqc")
        val read = CompletableDeferred<Unit>()
        val actions = actions(
            object : DataStore<Preferences> by saved {
                override val data = flow {
                    read.await()
                    emitAll(saved.data)
                }
            },
        )
        actions.openLive("xqc")
        actions.openLive("somebody")
        assertEquals(emptyList<String>(), opened)

        read.complete(Unit)
        assertEquals(listOf("xqc"), opened)
        assertEquals(listOf("xqc"), channels.channels.value)
    }

    /** Twitch would refuse both; an older login lacks the scope. */
    @Test
    fun moderatedChannelsAreNotAskedForWithoutTheRightLogin() = runTest {
        val actions = actions("xqc")
        assertEquals(emptyList<HelixChannelSearch>(), actions.moderatedToAdd())
        account = Account("me", "1", "token", refreshToken = null, expiresAt = Long.MAX_VALUE, scopes = emptySet())
        assertEquals(emptyList<HelixChannelSearch>(), actions.moderatedToAdd())
    }
}
