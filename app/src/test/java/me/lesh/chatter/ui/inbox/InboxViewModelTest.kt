package me.lesh.chatter.ui.inbox

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MentionInboxRepository
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.UserPictures
import me.lesh.chatter.chat.WhisperFiles
import me.lesh.chatter.chat.WhisperInboxRepository
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.ui.PersonActions
import me.lesh.chatter.ui.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.EmptyCoroutineContext

/** What the inbox's tabs do, also when the user leaves them at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    @get:Rule
    val disk = TemporaryFolder()

    private val owner = MutableStateFlow<String?>("1")
    private val saveData = MutableStateFlow(false)
    private val picturesAsked = mutableListOf<String>()

    private suspend fun TestScope.mentions(vararg ids: String) =
        MentionInboxRepository(MemoryStore(), owner, backgroundScope).also { inbox ->
            ids.forEach { id ->
                inbox.add(ChatItem(id = id, channel = "room", kind = MessageKind.Chat, timestamp = 0, login = "a", text = "hi"), read = false, account = "1")
            }
            runCurrent()
        }

    private fun TestScope.inbox(mentions: MentionInboxRepository) = InboxViewModel(
        account = { null },
        mentionInbox = mentions,
        whisperInbox = WhisperInboxRepository(
            WhisperFiles(disk.root.resolve("whispers"), UnsavedChanges()),
            MemoryStore(),
            owner,
            MutableStateFlow(listOf("1")),
            backgroundScope,
            io = EmptyCoroutineContext,
        ),
        saved = SavedMessages(MemoryStore(), backgroundScope),
        userPictures = UserPictures({ logins -> picturesAsked += logins; emptyMap() }, backgroundScope),
        settings = MutableStateFlow(Settings()),
        powerSaveMode = MutableStateFlow(false),
        saveData = saveData,
        hiddenEmotes = MutableStateFlow(HiddenEmotes.NONE),
        emoteVersion = MutableStateFlow(0),
        nicknames = MutableStateFlow(emptyMap()),
        notes = MutableStateFlow(emptyMap()),
        blockedLogins = MutableStateFlow(emptySet()),
        channels = MutableStateFlow(emptyList()),
        channelInfo = MutableStateFlow(emptyMap()),
        images = { error("Nothing is drawn") },
        stillImages = { error("Nothing is drawn") },
        draw = { emptyList() },
        knownChatters = { emptyList() },
        personActions = { tell ->
            PersonActions(backgroundScope, { emptyList() }, { _, _ -> true }, { _, _ -> false }, { _, _ -> true }, tell)
        },
        lastingScope = backgroundScope,
    )

    @Test
    fun aMentionIsReadAlthoughOpeningItLeavesTheInbox() = runTest {
        val mentions = mentions("m1", "m2")
        val vm = inbox(mentions)
        vm.markRead(mentions.mentions.value.first { it.id == "m1" })
        ViewModelStore().apply { put("inbox", vm) }.clear()
        runCurrent()
        assertEquals(listOf("m2"), mentions.mentions.value.filterNot { it.read }.map { it.id })
    }

    @Test
    fun picturesAreNotLookedUpWhileSavingData() = runTest {
        val vm = inbox(mentions())
        saveData.value = true
        vm.requestPictures(listOf("friend"))
        advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), picturesAsked)
        saveData.value = false
        vm.requestPictures(listOf("friend"))
        advanceTimeBy(1_000)
        assertEquals(listOf("friend"), picturesAsked)
    }

    @Test
    fun theInboxItselfSaysWhenANicknameDidNotFit() = runTest {
        val vm = inbox(mentions())
        vm.person.setNickname("friend", "Fr")
        assertEquals(UiMessage(R.string.list_full), vm.messages.first())
    }
}
