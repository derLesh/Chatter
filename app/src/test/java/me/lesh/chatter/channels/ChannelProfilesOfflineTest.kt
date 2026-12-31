package me.lesh.chatter.channels

import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MemoryStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** Names and pictures of channels that came into the list without a network. */
class ChannelProfilesOfflineTest {
    private val scope = TestScope(StandardTestDispatcher())
    private var online = true

    /** Those asked for, request by request. */
    private val asked = mutableListOf<List<String?>>()
    private val twitch = FakeTwitchLogin { request ->
        if (!online) throw IOException("Unable to resolve host")
        val logins = request.url.queryParameterValues("login")
        // The login itself asks without one.
        if (logins.isNotEmpty()) asked += logins
        (logins - "gone").joinToString(",", """{"data":[""", "]}") {
            """{"id":"id-$it","login":"$it","display_name":"${it?.uppercase()}","profile_image_url":"https://cdn/$it.png"}"""
        }
    }
    private val channels = ChannelRepository(MemoryStore(), twitch.helix, scope)

    init {
        runBlocking { twitch.logIn("1") }
    }

    @After
    fun stop() = scope.cancel()

    private fun restoreBackupOf(vararg logins: String) = runBlocking {
        channels.restore(logins.toList(), names = emptyMap(), notificationsOff = emptySet(), hiddenUnread = emptySet())
        scope.advanceUntilIdle()
    }

    private fun connectAgain() = runBlocking {
        online = true
        channels.retryMissing()
        scope.advanceUntilIdle()
    }

    @Test
    fun theyComeOnceThereIsANetwork() {
        restoreBackupOf("early")
        online = false
        restoreBackupOf("early", "late")
        asked.clear()
        // The chat may tell the id first.
        runBlocking { channels.rememberId("late", "id-late") }

        connectAgain()

        assertEquals("https://cdn/late.png", channels.info.value["late"]?.avatarUrl)
        assertEquals("LATE", channels.info.value["late"]?.displayName)
        assertEquals("only what is missing", listOf(listOf("late")), asked)
    }

    @Test
    fun aChannelAddedWithoutItsPictureGetsItLater() {
        runBlocking { channels.add("late", HelixChannelSearch("id-late", "late", "LATE")) }
        scope.advanceUntilIdle()
        assertEquals(null, channels.info.value["late"]?.avatarUrl)

        connectAgain()

        assertEquals("https://cdn/late.png", channels.info.value["late"]?.avatarUrl)
    }

    @Test
    fun aChannelTwitchDoesNotKnowIsNotAskedForEachTime() {
        online = false
        restoreBackupOf("gone")

        repeat(3) { connectAgain() }

        assertEquals(listOf(listOf("gone")), asked)
    }

    @Test
    fun aChannelRemovedMeanwhileIsNotAskedFor() {
        online = false
        restoreBackupOf("late")
        runBlocking { channels.remove("late") }
        scope.advanceUntilIdle()

        connectAgain()

        assertEquals(emptyList<List<String?>>(), asked)
    }
}
