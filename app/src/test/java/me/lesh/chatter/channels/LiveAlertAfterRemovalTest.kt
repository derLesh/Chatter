package me.lesh.chatter.channels

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A followed channel's live notification while the channel is added, removed and put back: the last choice counts. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveAlertAfterRemovalTest {
    private val channels = ChannelRepository(
        MemoryStore(),
        HelixApi(OkHttpClient()) { null },
        TestScope(UnconfinedTestDispatcher()).backgroundScope,
    )

    private suspend fun notifies(login: String) = channels.liveAlerts.value.wanted(login, inList = channels.has(login))

    /** Turned on as a followed channel, then added. */
    private suspend fun addWithAlertOn() {
        channels.setLiveAlert("lirik", enabled = true)
        channels.add("lirik")
        assertTrue(notifies("lirik"))
    }

    @Test
    fun turnedOffInTheListItStaysOffOnceRemoved() = runBlocking {
        addWithAlertOn()
        channels.setLiveAlert("lirik", enabled = false)
        val removed = channels.remove("lirik")!!
        assertFalse(notifies("lirik"))

        channels.putBack(removed)
        assertFalse("undone", notifies("lirik"))
        channels.remove("lirik")
        assertFalse("removed again", notifies("lirik"))
    }

    @Test
    fun turnedOffAndOnAgainItStaysOnOnceRemoved() = runBlocking {
        addWithAlertOn()
        channels.setLiveAlert("lirik", enabled = false)
        channels.putBack(channels.remove("lirik")!!)
        channels.setLiveAlert("lirik", enabled = true)
        channels.remove("lirik")
        assertTrue(notifies("lirik"))
    }

    /** 0.20.0 left a channel turned off and removed in both lists, in its backups too. */
    @Test
    fun turnedOffAndRemovedIn0200ItStaysOffUntilTurnedOn() = runBlocking {
        channels.restoreLiveAlerts(on = listOf("lirik"), off = listOf("lirik"))
        assertFalse(notifies("lirik"))
        channels.setLiveAlert("lirik", enabled = true)
        assertTrue(notifies("lirik"))
    }

    @Test
    fun turnedOnBeforeTheRemovalIsUndoneItStaysOn() = runBlocking {
        channels.add("lirik")
        channels.setLiveAlert("lirik", enabled = false)
        val removed = channels.remove("lirik")!!
        channels.setLiveAlert("lirik", enabled = true)
        channels.putBack(removed)
        assertTrue(notifies("lirik"))
    }
}
