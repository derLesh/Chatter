package me.lesh.chatter.channels

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The profile info of the last start, read while the login is restored rather than before it. */
class ChannelCacheTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val cached = listOf(
        ChannelInfo("forsen", id = "22484632", displayName = "forsen", avatarUrl = "https://forsen.png"),
        ChannelInfo("xqc", id = "71092938", displayName = "xQc", avatarUrl = "https://xqc.png"),
    )
    private val store = MemoryStore(
        preferencesOf(
            stringPreferencesKey("channels") to "forsen,xqc",
            stringPreferencesKey("channel_info") to AppJson.encodeToString(cached),
        ),
    )
    private val channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, scope)

    init {
        scope.advanceUntilIdle()
    }

    @After
    fun stop() = scope.cancel()

    @Test
    fun liveStatusFromBeforeTheReadKeepsTheCachedProfile() {
        channels.applyLive(listOf("xqc"), listOf(HelixStream(userLogin = "xqc", viewerCount = 50_000, title = "react")))
        runBlocking { channels.loadCache() }
        scope.advanceUntilIdle()

        val xqc = channels.info.value.getValue("xqc")
        assertEquals("71092938", xqc.id)
        assertEquals("xQc", xqc.displayName)
        assertEquals("https://xqc.png", xqc.avatarUrl)
        assertTrue(xqc.isLive)
        assertEquals(50_000, xqc.viewers)
    }

    @Test
    fun aStreamsStartIsKeptWhileItRunsAndNeverStored() {
        val started = "2026-12-29T18:00:00Z"
        channels.applyLive(listOf("forsen", "xqc"), listOf(HelixStream(userLogin = "xqc", startedAt = started)))
        scope.advanceUntilIdle()
        assertEquals(1_798_567_200_000, channels.info.value.getValue("xqc").liveSince)
        assertNull(channels.info.value.getValue("forsen").liveSince)

        runBlocking { channels.rememberId("forsen", "1") }
        val stored = runBlocking { store.data.first()[stringPreferencesKey("channel_info")]!! }
        assertTrue(AppJson.decodeFromString<List<ChannelInfo>>(stored).none { it.liveSince != null })

        channels.applyLive(listOf("xqc"), listOf(HelixStream(userLogin = "xqc", startedAt = "2026-12-29T19:00:00Z")))
        scope.advanceUntilIdle()
        assertEquals("the next stream has its own start", 1_798_570_800_000, channels.info.value.getValue("xqc").liveSince)

        channels.applyLive(listOf("xqc"), emptyList())
        scope.advanceUntilIdle()
        assertNull(channels.info.value.getValue("xqc").liveSince)
    }

    @Test
    fun aStreamWithoutAStartIsLiveAllTheSame() {
        channels.applyLive(listOf("xqc"), listOf(HelixStream(userLogin = "xqc", viewerCount = 5)))
        scope.advanceUntilIdle()
        val xqc = channels.info.value.getValue("xqc")
        assertTrue(xqc.isLive)
        assertNull(xqc.liveSince)
    }

    @Test
    fun anIdLearnedBeforeTheReadDoesNotDropTheRestOfTheCache() {
        runBlocking { channels.rememberId("forsen", "1") }

        val stored = runBlocking { store.data.first()[stringPreferencesKey("channel_info")]!! }
        val byLogin = AppJson.decodeFromString<List<ChannelInfo>>(stored).associateBy { it.login }
        assertEquals("1", byLogin.getValue("forsen").id)
        assertEquals("71092938", byLogin.getValue("xqc").id)
    }

    @Test
    fun aRemovedChannelLeavesTheStoredCacheButNotTheOneInMemory() {
        runBlocking {
            channels.remove("xqc")
            channels.rememberId("forsen", "1")
        }

        val stored = runBlocking { store.data.first()[stringPreferencesKey("channel_info")]!! }
        assertEquals(listOf("forsen"), AppJson.decodeFromString<List<ChannelInfo>>(stored).map { it.login })
        // Undoing the removal brings its picture and id back without asking Twitch.
        assertEquals("71092938", channels.idOf("xqc"))
    }

    /** Nothing here can ask Twitch. */
    @Test
    fun theIdAChannelWasAddedWithIsThereAtOnceAndKeptWhenTwitchDoesNotAnswer() {
        var idWhenListed: String? = null
        scope.launch { channels.channels.first { "lirik" in it }.also { idWhenListed = channels.idOf("lirik") } }
        scope.launch { channels.add("lirik", HelixChannelSearch("23161357", "lirik", "LIRIK")) }
        scope.advanceUntilIdle()
        assertEquals("23161357", idWhenListed)

        val stored = runBlocking { store.data.first()[stringPreferencesKey("channel_info")]!! }
        assertEquals("23161357", AppJson.decodeFromString<List<ChannelInfo>>(stored).single { it.login == "lirik" }.id)
    }

    @Test
    fun aNameThatIsNoChannelOrFindsNoRoomLeavesNoId() {
        runBlocking {
            channels.add("not a channel", HelixChannelSearch("1", "not a channel", ""))
            store.edit { it[stringPreferencesKey("channels")] = List(ChannelRepository.MAX_PAGES) { n -> "channel$n" }.joinToString(",") }
            assertEquals(ChannelRepository.Added.NoRoom, channels.add("lirik", HelixChannelSearch("2", "lirik", "LIRIK")))
        }
        assertEquals(null, channels.idOf("not a channel"))
        assertEquals(null, channels.idOf("lirik"))
    }

    @Test
    fun readingTwiceKeepsWhatChangedInBetween() {
        runBlocking {
            channels.loadCache()
            channels.rememberId("forsen", "1")
            channels.loadCache()
        }
        scope.advanceUntilIdle()
        assertEquals("1", channels.info.value.getValue("forsen").id)
    }
}
