package me.lesh.chatter.ui.inbox

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.OutgoingWhisper
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.chat.WhisperOutbox
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.WhisperResult
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.ui.InputEmotes
import me.lesh.chatter.ui.PickerEmotes
import me.lesh.chatter.ui.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** One whisper conversation: what is on its way to Twitch, and the whisper being written. */
@OptIn(ExperimentalCoroutinesApi::class)
class WhisperViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private val friend = WhisperTarget("friend", "7", "Friend")
    private val kappa = Emote("Kappa", "25", "", EmoteProvider.Twitch)
    private var account: String? = "me"
    private val conversations = MutableStateFlow(emptyList<WhisperConversation>())
    private val onScreen = MutableStateFlow<WhisperPartner?>(null)
    private val drafts = WhisperDrafts()
    private val twitch = CompletableDeferred<WhisperResult>()
    private val cleared = mutableListOf<String>()
    private var namesGathered = 0

    private fun TestScope.outbox() = WhisperOutbox(backgroundScope) { twitch.await() }

    /** Collected like by its page. */
    private fun TestScope.open(target: WhisperTarget = friend, outbox: WhisperOutbox = outbox()): WhisperViewModel {
        val settings = MutableStateFlow(Settings(mentionWithAt = false))
        val vm = WhisperViewModel(
            target = target,
            drafts = drafts,
            settings = settings,
            emotes = PickerEmotes(
                listed = InputEmotes(settings, MutableStateFlow(0), MutableStateFlow(HiddenEmotes.NONE)) { channel ->
                    if (channel == null) listOf(kappa) else error("A whisper belongs to no channel")
                },
                version = MutableStateFlow(0),
                owners = { emptyMap() },
                emoji = { emptyList() },
                emojiReady = { null },
                recent = MutableStateFlow(emptyList()),
                reload = {},
            ),
            emoteVersion = MutableStateFlow(0),
            ownUserId = { account },
            conversations = conversations,
            outbox = outbox,
            onScreen = onScreen,
            markRead = {},
            clear = { cleared += it.login },
            draw = { _, _ -> emptyMap() },
            names = { namesGathered++; listOf("Kate") },
            rememberEmote = {},
            lastingScope = backgroundScope,
            worker = StandardTestDispatcher(testScheduler),
        )
        backgroundScope.launch { vm.conversation.collect {} }
        runCurrent()
        return vm
    }

    private fun typed(text: String) = TextFieldValue(text, TextRange(text.length))

    private fun whisper(id: String, at: Long) =
        InboxWhisper(id = id, login = "friend", userId = "7", displayName = "Friend", text = id, timestamp = at, owner = "me")

    private fun conversation(vararg whispers: InboxWhisper) =
        WhisperConversation("7", "friend", "7", "Friend", color = null, whispers = whispers.toList(), unread = 0)

    @Test
    fun aWhisperBeingSentShowsOnceAlsoWhenTheInboxHasIt() = runTest {
        conversations.value = listOf(conversation(whisper("old", at = 1)))
        val vm = open()
        vm.draft.onTextChange(typed(" hello "))
        assertTrue(vm.send())
        runCurrent()
        assertEquals("", vm.draft.text.text)
        val sent = vm.conversation.value.unsent.single()
        assertEquals("hello", sent.text)
        assertEquals(listOf(sent.id, "old"), vm.conversation.value.whispers.map { it.id })

        conversations.value = listOf(conversation(sent.asInboxWhisper(), whisper("old", at = 1)))
        runCurrent()
        assertEquals(listOf(sent.id, "old"), vm.conversation.value.whispers.map { it.id })
        assertTrue(vm.conversation.value.unsent.isEmpty())
    }

    @Test
    fun aDraftIsNotForWhoeverHasTheLoginNow() = runTest {
        open(friend.copy(userId = null)).draft.onTextChange(typed("before the id was known"))
        assertEquals("before the id was known", open().draft.text.text)
        open().draft.onTextChange(typed("for 7"))
        assertEquals("", open(friend.copy(userId = "8")).draft.text.text)
        assertEquals("for 7", open().draft.text.text)
    }

    @Test
    fun whispersToOthersAndFromOtherAccountsStayOut() = runTest {
        val outbox = outbox()
        outbox.send("other", "friend", "7", "from the other account")
        outbox.send("me", "someone", "8", "to someone else")
        assertTrue(open(outbox = outbox).conversation.value.whispers.isEmpty())
    }

    @Test
    fun withoutAnAccountTheWhisperStaysInTheInput() = runTest {
        val vm = open()
        vm.draft.onTextChange(typed("hello"))
        account = null
        assertFalse(vm.send())
        runCurrent()
        assertEquals("hello", vm.draft.text.text)
        assertTrue(vm.conversation.value.unsent.isEmpty())
    }

    @Test
    fun aDraftIsThereAgainForItsPersonAndAccountOnly() = runTest {
        val written = TextFieldValue("half a thought", TextRange(4))
        open().draft.onTextChange(written)
        assertEquals(written, open().draft.text)
        assertEquals("", open(WhisperTarget("someone", "8", "Someone")).draft.text.text)
        account = "other"
        assertEquals("", open().draft.text.text)
    }

    @Test
    fun aSentWhisperLeavesNoDraft() = runTest {
        val vm = open()
        vm.draft.onTextChange(typed("hello"))
        vm.send()
        assertEquals("", open().draft.text.text)
    }

    @Test
    fun offersItsOwnEmotesAndNamesButNoCommands() = runTest {
        val vm = open()
        vm.draft.onTextChange(typed("/ban"))
        runCurrent()
        assertTrue(vm.draft.suggestions.isEmpty())

        vm.draft.onTextChange(typed("hi K"))
        runCurrent()
        assertTrue(vm.draft.suggestions.isEmpty())
        vm.draft.onTextChange(typed("hi Ka"))
        runCurrent()
        assertEquals(listOf(Suggestion.EmoteSuggestion(kappa), Suggestion.UserSuggestion("Kate")), vm.draft.suggestions)
        vm.draft.applySuggestion(vm.draft.suggestions.first())
        assertEquals("hi Kappa ", vm.draft.text.text)
        assertEquals("gathering them holds up the chat", 1, namesGathered)
    }

    @Test
    fun anEmotePickedGoesInAtTheCursor() = runTest {
        val vm = open()
        vm.draft.onTextChange(TextFieldValue("hi there", TextRange(2)))
        vm.draft.insert("Kappa")
        assertEquals("hi Kappa there", vm.draft.text.text)
    }

    @Test
    fun deletingGoesOnAfterTheConversationClosed() = runTest {
        conversations.value = listOf(conversation(whisper("old", at = 1)))
        val vm = open()
        vm.delete()
        ViewModelStore().apply { put("whisper", vm) }.clear()
        runCurrent()
        assertEquals(listOf("friend"), cleared)
    }

    @Test
    fun deletingTakesTheWhispersTwitchRefusedAlong() = runTest {
        conversations.value = listOf(conversation(whisper("old", at = 1)))
        val outbox = outbox()
        val vm = open(outbox = outbox)
        vm.draft.onTextChange(typed("hello"))
        vm.send()
        twitch.complete(WhisperResult(sent = false, message = "Not allowed"))
        runCurrent()
        assertEquals(1, vm.conversation.value.unsent.size)
        vm.delete()
        runCurrent()
        assertEquals(emptyList<OutgoingWhisper>(), vm.conversation.value.unsent)
        assertEquals(listOf("friend"), cleared)
    }

    @Test
    fun aConversationSlidingOutLeavesTheOneOpenedOverItOnScreen() = runTest {
        val vm = open()
        val someone = WhisperPartner("someone", "8")
        vm.showing(vm.conversation.value.partner)
        vm.showing(someone)
        vm.left(vm.conversation.value.partner)
        assertEquals(someone, onScreen.value)
        vm.left(someone)
        assertEquals(null, onScreen.value)
    }
}
