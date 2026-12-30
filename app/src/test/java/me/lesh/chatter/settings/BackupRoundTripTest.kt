package me.lesh.chatter.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.HiddenBadge
import me.lesh.chatter.badges.HiddenBadgeRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.NicknameRepository
import me.lesh.chatter.chat.NoteRepository
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.emotes.HiddenEmoteRepository
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A backup written on one phone and restored on a fresh install, through the real repositories. */
class BackupRoundTripTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One install: its own store, and a Twitch API that is never logged in. */
    private inner class Phone(
        private val store: DataStore<Preferences> = MemoryStore(),
        ruleStore: DataStore<Preferences> = store,
    ) {
        val settings = SettingsRepository(store, scope)
        val rules = RuleRepository(ruleStore, scope)
        val nicknames = NicknameRepository(store, scope)
        val channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, scope)
        val hiddenEmotes = HiddenEmoteRepository(store, scope)
        val notes = NoteRepository(store, scope)
        val hiddenBadges = HiddenBadgeRepository(store, scope)
        val saved = SavedMessages(store, scope)
        val backups = BackupManager(
            settings,
            rules,
            nicknames,
            notes,
            saved,
            hiddenEmotes,
            hiddenBadges,
            channels,
            scope,
        )

        /** Restores [text] and returns the parts that could not be written. */
        suspend fun restore(text: String): Set<BackupPart> {
            backups.restore(backups.read(text)!!.backup)
            return restored()
        }

        suspend fun restored(): Set<BackupPart> =
            withTimeout(5_000) { backups.restoring.filterIsInstance<RestoreState.Done>().first() }.notWritten

        /** The choices once something is stored; a missing choice fails instead of waiting forever. */
        suspend fun liveAlerts(): LiveAlertChoices =
            withTimeout(5_000) { channels.liveAlerts.first { it != LiveAlertChoices() } }

        /** Waits for [expected]; the store's flow can still show the first of two changes. */
        suspend fun liveAlertsReach(expected: LiveAlertChoices) {
            withTimeout(5_000) { channels.liveAlerts.first { it == expected } }
        }
    }

    @After
    fun stop() = scope.cancel()

    @Test
    fun liveAlertChoicesMoveToANewPhone() = runBlocking {
        val old = Phone()
        old.channels.add("forsen")
        // Only followed, not in the list.
        old.channels.setLiveAlert("xqc", enabled = true)
        old.channels.setLiveAlert("forsen", enabled = false)
        val expected = LiveAlertChoices(on = setOf("xqc"), off = setOf("forsen"))
        old.liveAlertsReach(expected)

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        new.liveAlertsReach(expected)
    }

    /** As when Android ended the app behind its file picker, and the file chosen there is written right after the start. */
    @Test
    fun aBackupMadeRightAfterTheStartHasEverything() = runBlocking {
        val full = atItsLimits()
        val store = MemoryStore()
        Phone(store).restore(SettingsBackup.encode(full).decodeToString())

        val restarted = Phone(SlowlyReadStore(store))
        val backup = SettingsBackup.decode(restarted.backups.export().decodeToString())

        assertEquals(full, backup.copy(createdAt = 1))
    }

    @Test
    fun hiddenEmotesMoveToANewPhone() = runBlocking {
        val old = Phone()
        val kekw = Emote("KEKW", "1", "https://cdn.7tv.app/emote/1/2x.webp", EmoteProvider.SevenTv)
        old.hiddenEmotes.hide(kekw, "xqc")
        val expected = withTimeout(5_000) { old.hiddenEmotes.hidden.first { !it.isEmpty() } }

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        assertEquals(expected, withTimeout(5_000) { new.hiddenEmotes.hidden.first { !it.isEmpty() } })
    }

    @Test
    fun hiddenBadgesMoveToANewPhone() = runBlocking {
        val old = Phone()
        old.hiddenBadges.hide(Badge("https://static-cdn.jtvnw.net/badges/v1/p/2", "Predicted Blue (1)", BadgeProvider.Twitch, "predictions"))
        withTimeout(5_000) { old.hiddenBadges.hidden.first { it.isNotEmpty() } }

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        assertEquals(setOf("Twitch/predictions"), withTimeout(5_000) { new.hiddenBadges.hiddenKinds.first { it.isNotEmpty() } })
    }

    @Test
    fun notesMoveToANewPhone() = runBlocking {
        val old = Phone()
        old.notes.set("Forsen", "  Banned before for spam ")
        val expected = mapOf("forsen" to "Banned before for spam")
        withTimeout(5_000) { old.notes.notes.first { it == expected } }

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        assertEquals(expected, withTimeout(5_000) { new.notes.notes.first { it.isNotEmpty() } })
    }

    @Test
    fun savedMessagesAndSnippetsMoveToANewPhone() = runBlocking {
        val old = Phone()
        val message = SavedMessage("m1", "forsen", "forsen", "forsen", "Kappa 123", 1_000, emotes = mapOf("Kappa" to "25"))
        old.saved.save(message)
        old.saved.putSnippet("hello chat")
        withTimeout(5_000) { old.saved.snippets.first { it.isNotEmpty() } }
        withTimeout(5_000) { old.saved.messages.first { it.isNotEmpty() } }

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        assertEquals(listOf(message), withTimeout(5_000) { new.saved.messages.first { it.isNotEmpty() } })
        assertEquals(listOf("hello chat"), withTimeout(5_000) { new.saved.snippets.first { it.isNotEmpty() } }.map { it.text })
    }

    @Test
    fun twoSnippetsThatReadTheSameBothMove() = runBlocking {
        val old = Phone()
        old.saved.putSnippet("hello")
        old.saved.putSnippet("bye")
        val bye = withTimeout(5_000) { old.saved.snippets.first { it.size == 2 } }.first { it.text == "bye" }
        old.saved.putSnippet("hello", bye.id)
        val expected = withTimeout(5_000) { old.saved.snippets.first { list -> list.size == 2 && list.all { it.text == "hello" } } }

        val new = Phone()
        new.restore(old.backups.export().decodeToString())

        assertEquals(expected, withTimeout(5_000) { new.saved.snippets.first { it.isNotEmpty() } })
    }

    @Test
    fun aBackupFromBeforeLiveAlertsKeepsThePhonesOwn() = runBlocking {
        val phone = Phone()
        phone.channels.setLiveAlert("xqc", enabled = true)
        val before = phone.liveAlerts()

        phone.restore("""{"app":"Chatter","channels":{"logins":["forsen"]}}""")

        assertEquals(before, phone.channels.liveAlerts.value)
    }

    @Test
    fun liveAlertsForNamesThatAreNoLoginsAreDropped() = runBlocking {
        val phone = Phone()
        val text = """{"app":"Chatter","channels":{"liveAlertsOn":["XQC","x,y","a b"],"liveAlertsOff":["#nope"]}}"""

        phone.restore(text)

        assertEquals(LiveAlertChoices(on = setOf("xqc")), phone.liveAlerts())
    }

    /** Every list at the most the app lets the user add. */
    private fun atItsLimits(): SettingsBackup {
        val grin = String(Character.toChars(0x1F600))
        val words = List(SettingsRepository.MAX_KEYWORDS) { "word$it" }
        fun login(i: Int) = "streamer_with_long_$i"
        return SettingsBackup(
            createdAt = 1,
            settings = Settings(
                mentionKeywords = words,
                muteKeywords = words,
                imageHosts = List(SettingsRepository.MAX_IMAGE_HOSTS) { "pictures$it.example.com" },
            ),
            rules = List(RuleRepository.MAX_RULES) { ChatRule("r$it", "x".repeat(RuleRepository.MAX_PATTERN)) },
            nicknames = List(NicknameRepository.MAX_NICKNAMES) { login(it) to "\u00fc".repeat(NicknameRepository.MAX_LENGTH) }.toMap(),
            notes = List(NoteRepository.MAX_NOTES) { login(it) to "\u4e16".repeat(NoteRepository.MAX_LENGTH) }.toMap(),
            savedMessages = List(SavedMessages.MAX_MESSAGES) {
                SavedMessage("m$it", login(it), login(it), login(it), grin.repeat(SendLimits.MAX_LENGTH), 1_000)
            },
            snippets = List(SavedMessages.MAX_SNIPPETS) { Snippet("s$it", grin.repeat(SendLimits.MAX_LENGTH)) },
            channels = ChannelBackup(logins = List(ChannelRepository.MAX_PAGES) { login(it) }, liveAlertsOn = emptyList(), liveAlertsOff = emptyList()),
            recentEmotes = List(40) { "Emote$it" },
            hiddenEmotes = List(HiddenEmoteRepository.MAX_HIDDEN) {
                HiddenEmote(EmoteProvider.SevenTv, "01H$it", "Emote$it", "https://cdn.7tv.app/emote/01H$it/2x.webp", login(it))
            },
            hiddenBadges = List(HiddenBadgeRepository.MAX_HIDDEN) { HiddenBadge(BadgeProvider.Twitch, "set$it", "Badge $it") },
            defaultImageHosts = ImageLinks.DEFAULT_HOSTS,
        )
    }

    @Test
    fun aBackupWithEverythingAtItsLimitComesBackTheSame() = runBlocking {
        val full = atItsLimits()
        val old = Phone()
        assertEquals(emptySet<BackupPart>(), old.restore(SettingsBackup.encode(full).decodeToString()))
        // Each repository reads the store on its own, so the export waits until every one has caught up.
        withTimeout(10_000) {
            old.settings.settings.first { it == full.settings }
            old.settings.recentEmotes.first { it == full.recentEmotes }
            old.rules.rules.first { it == full.rules }
            old.nicknames.nicknames.first { it == full.nicknames }
            old.notes.notes.first { it == full.notes }
            old.saved.messages.first { it == full.savedMessages }
            old.saved.snippets.first { it == full.snippets }
            old.hiddenEmotes.hidden.first { it.list == full.hiddenEmotes }
            old.hiddenBadges.hidden.first { it == full.hiddenBadges }
            old.channels.pages.first { it == full.channels?.logins }
        }

        val text = old.backups.export().decodeToString()
        val read = BackupCheck.readLimited(text.byteInputStream())
        assertNotNull("too large to be read back", read)
        val checked = Phone().backups.read(read!!)!!

        assertEquals(emptyMap<BackupPart, Int>(), checked.leftOut)
        assertEquals(0, checked.tooLong)
        assertEquals(full, checked.backup.copy(createdAt = 1))
    }

    @Test
    fun aFullListTakesNoMoreButCanStillBeChanged() = runBlocking {
        val phone = Phone()
        phone.restore(SettingsBackup.encode(atItsLimits()).decodeToString())

        assertFalse(phone.rules.save(ChatRule("new", "x")))
        assertTrue(phone.rules.save(ChatRule("r1", "changed")))
        assertFalse(phone.nicknames.set("newcomer", "New"))
        assertTrue(phone.nicknames.set("streamer_with_long_1", "Changed"))
        assertFalse(phone.notes.set("newcomer", "New"))
        assertTrue(phone.notes.set("newcomer", ""))
        assertFalse(phone.hiddenBadges.hide(Badge("https://static-cdn.jtvnw.net/badges/v1/p/2", "New", BadgeProvider.Twitch, "new")))
        val emote = Emote("New", "new", "https://cdn.7tv.app/emote/new/2x.webp", EmoteProvider.SevenTv)
        assertFalse(phone.hiddenEmotes.hide(emote, null))
        assertTrue(phone.hiddenEmotes.hide(emote.copy(id = "01H1"), null))
        assertFalse(phone.settings.updateMuteKeywords { it + "new" })
        assertTrue(phone.settings.updateMuteKeywords { it - "word1" + "new" })
        assertFalse(phone.settings.updateImageHosts { it + "new.example.com" })
        assertEquals(ChannelRepository.Added.NoRoom, phone.channels.add("newcomer"))
        assertEquals(ChannelRepository.Added.Channel("streamer_with_long_1"), phone.channels.add("streamer_with_long_1"))
        assertNull(phone.channels.saveGroup(null, "Both", listOf("streamer_with_long_1", "streamer_with_long_2")))
    }

    /** What was stored before there were limits. */
    @Test
    fun whatIsAboveALimitAlreadyStays() = runBlocking {
        val phone = Phone()
        val long = "a".repeat(NicknameRepository.MAX_LENGTH + 50)
        val words = List(SettingsRepository.MAX_KEYWORDS + 50) { "word$it" }
        phone.nicknames.replaceAll(mapOf("forsen" to long))
        phone.settings.replaceAll(Settings(muteKeywords = words))

        assertTrue(phone.nicknames.set("forsen", "b" + long.drop(1)))
        assertTrue(phone.settings.updateMuteKeywords { it - "word0" })

        assertEquals("b" + long.drop(1), withTimeout(5_000) { phone.nicknames.nicknames.first { it["forsen"]?.startsWith("b") == true } }["forsen"])
        assertEquals(words.drop(1), withTimeout(5_000) { phone.settings.settings.first { "word0" !in it.muteKeywords && it.muteKeywords.isNotEmpty() } }.muteKeywords)
    }

    @Test
    fun theRestoreFinishesAfterThePageIsGone() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val phone = Phone(GatedStore(gate))
        val page = CoroutineScope(Job() + Dispatchers.IO)
        page.launch {
            phone.backups.restore(phone.backups.read("""{"app":"Chatter","settings":{"fontSize":20},"nicknames":{"forsen":"F"}}""")!!.backup)
        }.join()
        page.cancel()
        assertEquals(RestoreState.Running, phone.backups.restoring.value)
        // Leaving the page must not forget a restore that still runs.
        phone.backups.dismissResult()
        assertEquals(RestoreState.Running, phone.backups.restoring.value)

        gate.complete(Unit)

        assertEquals(emptySet<BackupPart>(), phone.restored())
        assertEquals(20f, withTimeout(5_000) { phone.settings.settings.first { it != Settings() } }.fontSize)
        assertEquals(mapOf("forsen" to "F"), withTimeout(5_000) { phone.nicknames.nicknames.first { it.isNotEmpty() } })
        phone.backups.dismissResult()
        assertNull(phone.backups.restoring.value)
    }

    @Test
    fun aPartThatCannotBeWrittenIsNamedAndTheOthersAreRestored() = runBlocking {
        val broken = object : DataStore<Preferences> {
            override val data = MemoryStore().data
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("full")
        }
        val phone = Phone(ruleStore = broken)

        val failed = phone.restore("""{"app":"Chatter","rules":[{"id":"1","pattern":"a"}],"nicknames":{"forsen":"F"}}""")

        assertEquals(setOf(BackupPart.Rules), failed)
        assertEquals(mapOf("forsen" to "F"), withTimeout(5_000) { phone.nicknames.nicknames.first { it.isNotEmpty() } })
    }

    private class SlowlyReadStore(store: DataStore<Preferences>) : DataStore<Preferences> by store {
        override val data = store.data.onStart { delay(100) }
    }

    /** Writes only once [gate] is open. */
    private class GatedStore(private val gate: CompletableDeferred<Unit>) : DataStore<Preferences> {
        private val store = MemoryStore()
        override val data = store.data
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            gate.await()
            return store.updateData(transform)
        }
    }
}
