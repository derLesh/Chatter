package me.lesh.chatter.channels

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.settings.ChannelOrder
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelSortingTest {
    private val order = MutableStateFlow(ChannelOrder.Own)
    private val withNews = MutableStateFlow(emptySet<String>())
    private val mentions = MutableStateFlow(emptyMap<String, Int>())
    private val active = MutableStateFlow<String?>(null)
    private lateinit var channels: ChannelRepository

    private fun TestScope.sorting(vararg pages: String, groups: List<ChannelGroup> = emptyList()): ChannelSorting {
        val here = TestScope(UnconfinedTestDispatcher(testScheduler)).backgroundScope
        val store = MemoryStore(
            preferencesOf(
                stringPreferencesKey("channels") to pages.joinToString(","),
                stringPreferencesKey("channel_groups") to AppJson.encodeToString(groups),
            ),
        )
        channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, here)
        return ChannelSorting(channels, order, withNews, mentions, active, here)
    }

    /** Opens [page] the way the chat does: it is active first and counts as read a moment later. */
    private fun open(page: String) {
        active.value = page
        withNews.value -= page
        mentions.value -= page
    }

    @Test
    fun theOwnOrderIsBackAfterAnother() = runTest {
        val sorting = sorting("xqc", "forsen", "lirik")
        order.value = ChannelOrder.Alphabetical
        assertEquals(listOf("forsen", "lirik", "xqc"), sorting.pages.value)
        assertEquals("what is stored stays", listOf("xqc", "forsen", "lirik"), channels.pages.value)
        order.value = ChannelOrder.Own
        assertEquals(listOf("xqc", "forsen", "lirik"), sorting.pages.value)
    }

    @Test
    fun alphabeticalGoesByTheNamesShown() = runTest {
        val both = ChannelGroup("ab12", "Mine", listOf("xqc", "forsen"))
        val sorting = sorting("xqc", both.key, "zoe", "forsen", groups = listOf(both))
        order.value = ChannelOrder.Alphabetical
        channels.applyLive(listOf("xqc", "zoe", "forsen"), emptyList())
        channels.rename("zoe", "Ärger")
        channels.rename("xqc", "beta")
        assertEquals(listOf("zoe", "xqc", "forsen", both.key), sorting.pages.value)
    }

    @Test
    fun liveChannelsAndCombinedChatsWithOneComeFirst() = runTest {
        val both = ChannelGroup("ab12", "Mine", listOf("xqc", "forsen"))
        val sorting = sorting("lirik", "xqc", "forsen", both.key, groups = listOf(both))
        order.value = ChannelOrder.Live
        val logins = listOf("lirik", "xqc", "forsen")
        channels.applyLive(logins, listOf(HelixStream(userLogin = "forsen")))
        assertEquals(listOf("forsen", both.key, "lirik", "xqc"), sorting.pages.value)
        channels.applyLive(logins, emptyList())
        assertEquals(listOf("lirik", "xqc", "forsen", both.key), sorting.pages.value)
    }

    @Test
    fun unreadChannelsComeFirstInTheOwnOrder() = runTest {
        val sorting = sorting("a", "b", "c", "d")
        order.value = ChannelOrder.Unread
        withNews.value = setOf("d", "b")
        assertEquals(listOf("b", "d", "a", "c"), sorting.pages.value)
    }

    @Test
    fun theOpenChannelKeepsItsPlaceUntilItIsLeft() = runTest {
        val sorting = sorting("a", "b", "c", "d")
        order.value = ChannelOrder.Unread
        open("a")
        withNews.value = setOf("b", "d")
        open("b")
        assertEquals("read, but still open", listOf("b", "d", "a", "c"), sorting.pages.value)
        withNews.value += "c"
        assertEquals(listOf("b", "c", "d", "a"), sorting.pages.value)
        open("d")
        assertEquals(listOf("c", "d", "a", "b"), sorting.pages.value)
    }

    @Test
    fun aChannelWhoseUnreadMessagesAreNotShownStaysBack() = runTest {
        val sorting = sorting("a", "b")
        channels.setUnreadVisible("b", false)
        order.value = ChannelOrder.Unread
        withNews.value = setOf("b")
        assertEquals(listOf("a", "b"), sorting.pages.value)
    }

    @Test
    fun onlyMentionsCountWhenSortingByThem() = runTest {
        val sorting = sorting("a", "b", "c")
        order.value = ChannelOrder.Mentions
        withNews.value = setOf("b", "c")
        mentions.value = mapOf("b" to 0, "c" to 2)
        assertEquals(listOf("c", "a", "b"), sorting.pages.value)
    }
}
