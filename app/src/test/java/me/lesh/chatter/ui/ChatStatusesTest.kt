package me.lesh.chatter.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.ChatStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatStatusesTest {
    private val connection = MutableStateFlow<ChatStatus?>(null)
    private val loading = MutableStateFlow(emptySet<String>())
    private val failed = MutableStateFlow(emptySet<String>())
    private val both = ChannelGroup("a1b2c3d4", "Both", listOf("forsen", "xqc"))
    private val groups = MutableStateFlow(mapOf(both.key to both))
    private val statuses = ChatStatuses(connection, loading, failed, groups)

    @Test
    fun theHistoryComesBeforeTheConnectionAndAFailureLast() {
        assertNull(statuses.now("forsen"))
        failed.value = setOf("forsen")
        assertEquals(ChatStatus.HistoryFailed, statuses.now("forsen"))
        connection.value = ChatStatus.Reconnecting
        assertEquals(ChatStatus.Reconnecting, statuses.now("forsen"))
        loading.value = setOf("forsen")
        assertEquals(ChatStatus.LoadingHistory, statuses.now("forsen"))
        assertEquals("of its own channel only", ChatStatus.Reconnecting, statuses.now("lirik"))
    }

    @Test
    fun aCombinedChatWaitsForAnyOfItsChannels() {
        loading.value = setOf("xqc")
        assertEquals(ChatStatus.LoadingHistory, statuses.now(both.key))
        groups.value = emptyMap()
        assertNull(statuses.now(both.key))
    }

    @Test
    fun aShownPageHearsOnlyItsOwnChanges() = runTest {
        val heard = mutableListOf<ChatStatus?>()
        val page = launch { statuses.of("forsen").collect { heard += it } }
        runCurrent()
        loading.value = setOf("xqc")
        runCurrent()
        loading.value = setOf("xqc", "forsen")
        runCurrent()
        loading.value = emptySet()
        runCurrent()
        assertEquals(listOf(null, ChatStatus.LoadingHistory, null), heard)
        page.cancel()
    }

    /** The pager makes and drops pages with every swipe. */
    @Test
    fun aPageGoneFromTheScreenLeavesNothingRunning() = runTest {
        repeat(50) { swipe ->
            val page = launch { statuses.of("c$swipe").collect {} }
            runCurrent()
            assertEquals(1, connection.subscriptionCount.value)
            page.cancel()
            runCurrent()
        }
        assertEquals(listOf(0, 0, 0, 0), listOf(connection, loading, failed, groups).map { it.subscriptionCount.value })
    }
}
