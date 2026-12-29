package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.EmptyCoroutineContext

/**
 * A whisper is stored for the account Twitch sent it to, however long it took to get to the store
 * and whatever happened to the accounts on the way. Each person's whispers are a file of their own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WhisperInboxTest {
    @get:Rule
    val disk = TemporaryFolder()

    private val active = MutableStateFlow<String?>("b")
    private val accounts = MutableStateFlow(listOf("a", "b"))
    private val legacyKey = stringPreferencesKey("inbox_whispers")

    private fun inbox(
        scope: CoroutineScope,
        legacy: DataStore<Preferences> = MemoryStore(),
        perPerson: Int = WhisperInboxRepository.PER_PERSON,
        perAccount: Int = WhisperInboxRepository.PER_ACCOUNT,
    ) = WhisperInboxRepository(
        WhisperFiles(disk.root.resolve("whispers"), UnsavedChanges()),
        legacy,
        active,
        accounts,
        scope,
        io = EmptyCoroutineContext,
        perPerson = perPerson,
        perAccount = perAccount,
    )

    /** Holds the old list back until [open], like a slow disk at the start. */
    private class HeldStore(private val store: DataStore<Preferences> = MemoryStore()) : DataStore<Preferences> by store {
        private val gate = CompletableDeferred<Unit>()
        fun open() = gate.complete(Unit)

        override val data: Flow<Preferences> = flow {
            gate.await()
            emitAll(store.data)
        }
    }

    private fun whisper(id: String, owner: String?, login: String = "friend", userId: String? = "7", at: Long = 0) =
        InboxWhisper(id = id, login = login, userId = userId, displayName = login, text = "secret", timestamp = at, owner = owner)

    private fun fileOf(owner: String, person: String) = disk.root.resolve("whispers/$owner/$person.json")

    /** The inbox writes a moment after a change, from its background scope. */
    private fun TestScope.waitForWrites() {
        advanceTimeBy(WhisperInboxRepository.WRITE_DELAY_MS)
        runCurrent()
    }

    @Test
    fun aWhisperForTheOtherAccountStaysInItsInbox() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "a"))
        runCurrent()
        assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)

        active.value = "a"
        runCurrent()
        assertEquals(listOf("1"), inbox.whispers.value.map { it.id })
    }

    @Test
    fun aWhisperWaitingForTheStoreWhileItsAccountIsRemovedIsDropped() = runTest {
        val legacy = HeldStore()
        val inbox = inbox(backgroundScope, legacy)
        launch { inbox.add(whisper("1", owner = "a")) }
        runCurrent()

        accounts.value = listOf("b")
        legacy.open()
        runCurrent()

        active.value = "a"
        runCurrent()
        assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)
        assertFalse(fileOf("a", "7").exists())
    }

    /** The notification is built from the inbox, so the whisper must be in it by then. */
    @Test
    fun aWhisperIsAnnouncedOnceItIsKeptAndOnlyOnce() = runTest {
        val inbox = inbox(backgroundScope)
        val announced = mutableListOf<String>()
        backgroundScope.launch { inbox.arrivals.collect { announced += it.id } }
        runCurrent()
        inbox.add(whisper("1", owner = "b"), announce = true)
        assertEquals(listOf("1"), inbox.whispersWith("b", WhisperPartner("friend", null)).map { it.id })

        inbox.add(whisper("1", owner = "b"), announce = true)
        inbox.add(whisper("2", owner = "b"))
        inbox.add(whisper("3", owner = "gone"), announce = true)
        runCurrent()
        assertEquals(listOf("1"), announced)
    }

    @Test
    fun aWhisperGetsTheEmotesItLackedOnce() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "b"))
        inbox.markAllRead()
        inbox.addEmotes(whisper("1", owner = "b").copy(text = "other", emotes = "25:0-4"))
        inbox.addEmotes(whisper("1", owner = "b").copy(emotes = "1902:0-4"))
        runCurrent()
        val kept = inbox.whispers.value.single()
        assertEquals("25:0-4", kept.emotes)
        assertEquals("secret", kept.text)
        assertEquals(true, kept.read)
    }

    @Test
    fun emotesForAWhisperNotKeptAddNothing() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.addEmotes(whisper("1", owner = "b").copy(emotes = "25:0-4"))
        runCurrent()
        assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)
    }

    @Test
    fun aWhisperWithoutAnAccountIsNotStored() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = null))
        accounts.value.forEach { account ->
            active.value = account
            runCurrent()
            assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)
        }
    }

    @Test
    fun whispersAndWhatWasReadSurviveARestart() = runTest {
        val first = inbox(backgroundScope)
        first.add(whisper("1", owner = "b", at = 1))
        first.add(whisper("2", owner = "b", login = "other", userId = "8", at = 2))
        first.markConversationRead(first.conversations.value.conversationWith("friend", "7")!!)
        waitForWrites()

        val again = inbox(backgroundScope)
        runCurrent()
        assertEquals(listOf("2" to false, "1" to true), again.whispers.value.map { it.id to it.read })
    }

    @Test
    fun aChangeWritesOnlyTheFileOfThatPerson() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "b"))
        inbox.add(whisper("2", owner = "b", login = "other", userId = "8"))
        waitForWrites()
        assertTrue(fileOf("b", "7").setLastModified(0))
        assertTrue(fileOf("b", "8").setLastModified(0))

        inbox.markConversationRead(inbox.conversations.value.conversationWith("other", "8")!!)
        waitForWrites()
        assertEquals(0L, fileOf("b", "7").lastModified())
        assertTrue(fileOf("b", "8").lastModified() > 0)
    }

    @Test
    fun changesInARowAreWrittenOnceAMomentLaterOrAtOnceWhenAsked() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "b"))
        inbox.addEmotes(whisper("1", owner = "b").copy(emotes = "25:0-4"))
        advanceTimeBy(WhisperInboxRepository.WRITE_DELAY_MS - 1)
        assertFalse(fileOf("b", "7").exists())
        waitForWrites()
        assertEquals("25:0-4", AppJson.decodeFromString<List<InboxWhisper>>(fileOf("b", "7").readText()).single().emotes)

        inbox.add(whisper("2", owner = "b", login = "other", userId = "8"))
        inbox.saveNow()
        runCurrent()
        assertTrue(fileOf("b", "8").exists())
    }

    @Test
    fun whispersReadInTheirNotificationAreThoseOfThatPersonAndAccount() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "a"))
        inbox.add(whisper("2", owner = "a", login = "other", userId = "8"))
        inbox.add(whisper("1", owner = "b"))

        inbox.markReadWith("a", WhisperPartner("friend", "7"))
        assertEquals("the active account's stays unread", 1, inbox.unreadCount.value)
        active.value = "a"
        runCurrent()
        assertEquals(mapOf("1" to true, "2" to false), inbox.whispers.value.associate { it.id to it.read })

        inbox.saveNow().join()
        assertTrue(AppJson.decodeFromString<List<InboxWhisper>>(fileOf("a", "7").readText()).single().read)
    }

    @Test
    fun aBusyConversationDropsOnlyItsOwnOldestWhispers() = runTest {
        val inbox = inbox(backgroundScope, perPerson = 2, perAccount = 4)
        inbox.add(whisper("quiet", owner = "b", login = "other", userId = "8", at = 0))
        waitForWrites()
        (1..3).forEach { inbox.add(whisper("busy$it", owner = "b", at = it.toLong())) }
        assertEquals(listOf("busy3", "busy2", "quiet"), inbox.whispers.value.map { it.id })

        (4..5).forEach { inbox.add(whisper("new$it", owner = "b", login = "third", userId = "9", at = it.toLong())) }
        assertEquals("the account's oldest goes", listOf("new5", "new4", "busy3", "busy2"), inbox.whispers.value.map { it.id })
        waitForWrites()
        assertFalse(fileOf("b", "8").exists())
    }

    @Test
    fun theOldListMovesIntoFilesAndOnlyWhispersWithoutAnOwnerStay() = runTest {
        val sentTwice = listOf(
            whisper("sent-5-500", owner = "b", at = 5).copy(outgoing = true, text = "ok"),
            whisper("sent-5-500", owner = "b", at = 4).copy(outgoing = true, text = "ok"),
        )
        val old = sentTwice + whisper("1", owner = "a") + whisper("0", owner = null, userId = null)
        val legacy = MemoryStore(mutablePreferencesOf(legacyKey to AppJson.encodeToString(old)))
        val inbox = inbox(backgroundScope, legacy)
        runCurrent()

        assertEquals(listOf("sent-5-500", "sent-5-500-2"), inbox.whispers.value.map { it.id })
        assertTrue(fileOf("a", "7").exists())
        assertEquals(listOf("0"), AppJson.decodeFromString<List<InboxWhisper>>(legacy.data.first()[legacyKey]!!).map { it.id })

        accounts.value = listOf("b")
        inbox.adoptOwnerless(listOf("b"))
        assertNull(legacy.data.first()[legacyKey])
        assertEquals(listOf("sent-5-500", "sent-5-500-2", "0"), inbox.whispers.value.map { it.id })
    }

    @Test
    fun anOldListThatCannotBeReadIsKeptAsItIs() = runTest {
        val unreadable = """{"version":2,"whispers":[]}"""
        val legacy = MemoryStore(mutablePreferencesOf(legacyKey to unreadable))
        val inbox = inbox(backgroundScope, legacy)
        inbox.add(whisper("1", owner = "b"))
        assertEquals(unreadable, legacy.data.first()[legacyKey])
        assertEquals(listOf("1"), inbox.whispers.value.map { it.id })
    }

    @Test
    fun aRemovedAccountLeavesNothingInTheOldList() = runTest {
        val old = listOf(whisper("1", owner = "a"), whisper("2", owner = null))
        val legacy = MemoryStore(mutablePreferencesOf(legacyKey to AppJson.encodeToString(old)))
        disk.root.resolve("whispers").writeText("a file where the folder should be")
        val inbox = inbox(backgroundScope, legacy)
        runCurrent()
        inbox.forget(listOf("a"))
        assertFalse(legacy.data.first()[legacyKey].orEmpty().contains("\"owner\":\"a\""))
    }

    @Test
    fun aWhisperSentAgainKeepsItsPlaceBelowNewerOnes() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("newer", owner = "b", at = 9))
        inbox.addSent(SentWhisper(id = "again", owner = "b", login = "friend", userId = "7", displayName = null, text = "hi", timestamp = 5))
        assertEquals(listOf("newer", "again"), inbox.whispers.value.map { it.id })
    }

    @Test
    fun aFileThatCannotBeReadIsNeitherShownNorWrittenOver() = runTest {
        val broken = fileOf("b", "7").apply { parentFile!!.mkdirs(); writeText("not json") }
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "b"))
        inbox.add(whisper("2", owner = "b", login = "other", userId = "8"))
        inbox.clear()
        assertEquals("not json", broken.readText())
        assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)
        assertFalse(fileOf("b", "8").exists())
    }

    @Test
    fun aRemovedAccountTakesItsFilesAlong() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(whisper("1", owner = "a"))
        inbox.add(whisper("2", owner = "b"))
        waitForWrites()
        assertTrue(disk.root.resolve("whispers/a").exists())
        inbox.add(whisper("3", owner = "a", login = "other", userId = "8"))
        inbox.forget(listOf("a"))
        waitForWrites()
        assertFalse(disk.root.resolve("whispers/a").exists())
        assertEquals(listOf("2"), inbox.whispers.value.map { it.id })
    }

    /** The app ended after the files were written and before the old list was. */
    @Test
    fun anOldListMovedTwiceBringsItsWhispersOnce() = runTest {
        val old = listOf(
            whisper("sent-5-500", owner = "b", at = 5).copy(outgoing = true, text = "ok"),
            whisper("sent-5-500", owner = "b", at = 4).copy(outgoing = true, text = "ok"),
            whisper("1", owner = "b", at = 3),
        )
        fun legacy() = MemoryStore(mutablePreferencesOf(legacyKey to AppJson.encodeToString(old)))
        inbox(backgroundScope, legacy())
        runCurrent()
        val again = inbox(backgroundScope, legacy())
        runCurrent()
        assertEquals(listOf("sent-5-500", "sent-5-500-2", "1"), again.whispers.value.map { it.id })
    }

    @Test
    fun aSentWhisperForAnAccountNoLongerOnThePhoneIsDropped() = runTest {
        val inbox = inbox(backgroundScope)
        fun sentBy(owner: String) = SentWhisper("sent-$owner", owner, login = "mila", userId = "9", displayName = "Mila", text = "hi", timestamp = 5)
        inbox.addSent(sentBy("a"))
        inbox.addSent(sentBy("gone"))
        waitForWrites()
        assertTrue(disk.root.resolve("whispers/a").exists())
        assertFalse(disk.root.resolve("whispers/gone").exists())
    }
}
