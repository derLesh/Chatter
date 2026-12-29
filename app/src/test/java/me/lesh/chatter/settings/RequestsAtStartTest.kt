package me.lesh.chatter.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotListFiles
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteListFiles
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.emotes.KeptEmotes
import me.lesh.chatter.emotes.ProviderEmotes
import me.lesh.chatter.net.BotApi
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.update.UpdateRepository
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * What goes out while the settings are still being read, right after the start: until then their
 * defaults apply, which have every service on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RequestsAtStartTest {
    @get:Rule val folder = TemporaryFolder()

    /** The hosts asked, in order. */
    private val asked = mutableListOf<String>()

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(RightHere()))
        .addInterceptor { chain ->
            asked += chain.request().url.host
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(404).body("".toResponseBody()).build()
        }
        .build()

    /** Runs each request where it is made, so the test's clock covers it. */
    private class RightHere : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    /** The file as the last start left it, readable only once [read] is completed. */
    private class SlowStore(private val store: DataStore<Preferences> = MemoryStore()) : DataStore<Preferences> by store {
        val read = CompletableDeferred<Unit>()
        override val data = flow {
            read.await()
            emitAll(store.data)
        }
    }

    private lateinit var file: SlowStore

    /** The settings of a start whose user had made [choice] before. */
    private suspend fun TestScope.startAfter(choice: suspend SettingsRepository.() -> Unit): SettingsRepository {
        val stored = MemoryStore()
        SettingsRepository(stored, backgroundScope).choice()
        file = SlowStore(stored)
        return SettingsRepository(file, backgroundScope)
    }

    private fun TestScope.settingsAreRead() {
        file.read.complete(Unit)
        runCurrent()
    }

    private fun emotes(settings: SettingsRepository, files: EmoteListFiles? = null) = EmoteRepository(
        HelixApi(http) { "token" },
        ThirdPartyApi(http),
        providersOn = { settings.settings.value.emoteProvidersOn },
        awaitSettings = { settings.stored() },
        files = files,
    )

    @Test
    fun emotesAreAskedOnlyFromProvidersLeftOn() = runTest {
        val emotes = emotes(startAfter { updateEmoteProviders { setOf(EmoteProvider.Twitch, EmoteProvider.SevenTv) } })
        backgroundScope.launch { emotes.loadGlobal() }
        backgroundScope.launch { emotes.loadChannel(CHANNEL, userId = null) }
        runCurrent()
        assertEquals(emptyList<String>(), asked)

        settingsAreRead()
        assertEquals(listOf("7tv.io", "7tv.io"), asked)
    }

    @Test
    fun keptEmotesAndTwitchsOwnDoNotWait() = runTest {
        val files = EmoteListFiles(folder.root)
        fun kept(name: String) = KeptEmotes(ProviderEmotes(bttv = mapOf(name to Emote(name, name, "https://cdn.betterttv.net/emote/$name/2x", EmoteProvider.Bttv))))
        files.write(EmoteListFiles.GLOBAL, kept("everywhere"))
        files.write(CHANNEL, kept("here"))
        val emotes = emotes(startAfter { }, files)
        backgroundScope.launch { emotes.loadGlobal() }
        backgroundScope.launch { emotes.loadChannel(CHANNEL, userId = "9") }
        runCurrent()
        assertNotNull(emotes.lookup(CHANNEL, "everywhere"))
        assertNotNull(emotes.lookup(CHANNEL, "here"))
        assertTrue("api.twitch.tv" in asked)
    }

    @Test
    fun aChannelRemovedMeanwhileIsNotLoaded() = runTest {
        val emotes = emotes(startAfter { })
        backgroundScope.launch { emotes.loadChannel(CHANNEL, userId = null) }
        runCurrent()
        asked.clear()
        emotes.removeChannel(CHANNEL)
        settingsAreRead()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun badgePicturesAreNotAskedFromFfzWhileTheyAreOff() = runTest {
        val settings = startAfter { updateBadgeProviders { it - BadgeProvider.Ffz } }
        val badges = badges(settings)
        backgroundScope.launch { badges.loadChannel(CHANNEL, partner = true) }
        runCurrent()
        assertEquals("Twitch's badges do not wait", listOf("api.twitch.tv"), asked)

        settingsAreRead()
        assertEquals(listOf("api.twitch.tv"), asked)
    }

    /** With FFZ's emotes off, the emote repository does not bring the pictures. */
    @Test
    fun badgePicturesAreAskedFromFfzWhileOnlyItsEmotesAreOff() = runTest {
        val badges = badges(startAfter { updateEmoteProviders { it - EmoteProvider.Ffz } })
        backgroundScope.launch { badges.loadChannel(CHANNEL) }
        runCurrent()
        settingsAreRead()
        assertTrue("api.frankerfacez.com" in asked)
    }

    private fun badges(settings: SettingsRepository) = BadgeRepository(
        HelixApi(http) { "token" },
        ThirdPartyApi(http),
        ChatterApi(http),
        supporterTitle = { "" },
        contributorTitle = { "" },
        ffzRoomsOn = { BadgeProvider.Ffz in settings.stored().badgeProviders },
        ffzRoomFromEmotes = { EmoteProvider.Ffz in settings.stored().emoteProvidersOn },
        switchedOn = { settings.stored().badgeProviders },
    )

    private fun TestScope.updates(settings: SettingsRepository) =
        UpdateRepository(http, settings, "1.0.0", enabled = true, savesData = { it == MobileData.SaveData }, backgroundScope)

    @Test
    fun gitHubIsNotAskedForUpdatesWhileTheCheckIsOff() = runTest {
        val updates = updates(startAfter { setUpdateCheck(false) })
        updates.checkIfDue()
        runCurrent()
        settingsAreRead()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun gitHubIsNotAskedForUpdatesWhileDataIsSaved() = runTest {
        val updates = updates(startAfter { setMobileData(MobileData.SaveData) })
        updates.checkIfDue()
        runCurrent()
        settingsAreRead()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun gitHubIsAskedForUpdatesOnceTheSettingsAreRead() = runTest {
        val updates = updates(startAfter { })
        updates.checkIfDue()
        runCurrent()
        settingsAreRead()
        assertEquals(listOf("api.github.com"), asked)
    }

    @Test
    fun botsThatAreOffAreNotAsked() = runTest {
        val settings = startAfter { Bot.entries.forEach { setBotCommands(it, on = false) } }
        val bots = BotCommands(
            BotApi(http),
            BotListFiles(folder.root),
            backgroundScope,
            botsOn = { settings.stored().botCommands },
            io = StandardTestDispatcher(testScheduler),
        )
        backgroundScope.launch { bots.suggest("forsen", "!d") }
        runCurrent()
        settingsAreRead()
        assertEquals(emptyList<String>(), asked)
    }

    /** What is read right after waiting must not be the default any more. */
    @Test
    fun waitingForTheStoredSettingsPutsThemInPlace() = runTest {
        val settings = startAfter { setUpdateCheck(false) }
        val inPlace = async(start = CoroutineStart.UNDISPATCHED) {
            settings.stored()
            settings.settings.value.updateCheck
        }
        settingsAreRead()
        assertEquals(false, inPlace.await())
    }

    @Test
    fun aFileThatCannotBeReadKeepsNobodyWaiting() = runTest {
        val broken = object : DataStore<Preferences> by MemoryStore() {
            override val data = flow<Preferences> { throw IOException("unreadable") }
        }
        val app = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, _ -> })
        val settings = SettingsRepository(broken, app)
        val waiting = app.async { runCatching { settings.stored() }.exceptionOrNull() }
        advanceUntilIdle()
        assertTrue(waiting.isCompleted)
        assertTrue(waiting.await() is IOException)
    }

    private companion object {
        const val CHANNEL = "22484632"
    }
}
