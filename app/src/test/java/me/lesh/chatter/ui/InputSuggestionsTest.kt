package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotListFiles
import me.lesh.chatter.chat.BotLists
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class InputSuggestionsTest {
    private val scope = TestScope()
    private val composer = Composer(scope, NoSending).apply { show("room", listOf("room")) }
    private val picture = PictureSender(scope, NoSending) { _, _ -> }
    private val bots = object : BotLists {
        override suspend fun inChannel(bot: Bot, login: String) = error("No bots enabled")
        override suspend fun everywhere(bot: Bot) = error("No bots enabled")
    }

    private fun suggestions(
        settings: Settings = Settings(mentionWithAt = false),
        emotes: List<String> = emptyList(),
        role: ChatRole = ChatRole.Broadcaster,
        chatters: suspend (String) -> List<String>,
    ) = InputSuggestions(
        scope,
        composer,
        picture,
        words = WordSuggestions(
            settings = MutableStateFlow(settings),
            emotesFor = { emotes.map { name -> Emote(name, name, "", EmoteProvider.SevenTv) } },
            namesIn = { channel -> chatters(channel!!) },
            emoji = { emptyList() },
            rememberEmote = {},
        ),
        botCommands = BotCommands(bots, BotListFiles(File("unused")), scope, botsOn = { emptySet() }),
        twitchCommands = TwitchCommands { "Description" },
        roleIn = { role },
        worker = StandardTestDispatcher(scope.testScheduler),
    )

    private fun typed(text: String) = TextFieldValue(text, TextRange(text.length))

    @Test fun onlyChatOffersCommandsAndHints() {
        val input = suggestions { emptyList() }
        picture.open(listOf(Picture(File("photo.jpg"), "image/jpeg")), "room", null)
        input.onInputChange(typed("/ban"))
        input.onPictureTextChange(typed("/ban"))
        scope.runCurrent()
        assertTrue(picture.suggestions.isEmpty())
        input.applySuggestion(input.suggestions.filterIsInstance<Suggestion.CommandSuggestion>().first { it.command.name == "ban" })
        scope.runCurrent()
        assertEquals("/ban ", composer.input.text)
        assertEquals("/ban", picture.text.text)
        assertTrue(input.argumentHint != null)
        composer.show("other", listOf("other"))
        input.refresh(reset = true)
        assertNull(input.argumentHint)
        assertTrue(input.suggestions.isEmpty())
    }

    @Test fun applyingANameKeepsAnExplicitAtSignAndTheRestOfTheText() {
        val input = suggestions { listOf("Alice") }
        input.onInputChange(TextFieldValue("Hi @al there", TextRange(6)))
        scope.runCurrent()
        input.applySuggestion(input.suggestions.single())
        assertEquals(typed("Hi @Alice ").selection, composer.input.selection)
        assertEquals("Hi @Alice there", composer.input.text)
    }

    @Test fun anInsertedWordTakesTheOldSuggestionsAway() {
        val input = suggestions { listOf("Alice") }
        input.onInputChange(typed("@al"))
        scope.runCurrent()
        assertEquals(1, input.suggestions.size)
        input.insertEmote(Emote("Kappa", "25", "", EmoteProvider.Twitch))
        scope.runCurrent()
        assertTrue(input.suggestions.isEmpty())
    }

    @Test fun lateNamesCannotReplaceSuggestionsForAnotherChannel() {
        val slow = CompletableDeferred<List<String>>()
        val input = suggestions { if (it == "room") slow.await() else listOf("Andy") }
        input.onInputChange(typed("@a"))
        scope.runCurrent()
        composer.show("other", listOf("other"))
        input.onInputChange(typed("@a"))
        scope.runCurrent()
        slow.complete(listOf("Alice"))
        scope.runCurrent()
        assertEquals(listOf(Suggestion.UserSuggestion("Andy")), input.suggestions)
    }

    private val forgiving = Settings(forgiveTypos = true)

    private fun InputSuggestions.offered(text: String): List<String> {
        onInputChange(typed(text))
        scope.runCurrent()
        return suggestions.map {
            when (it) {
                is Suggestion.EmoteSuggestion -> it.emote.name
                is Suggestion.UserSuggestion -> "@" + it.name
                else -> it.toString()
            }
        }
    }

    @Test fun aTypoOffersEmotesAndNamesOnlyWithTheSetting() {
        val emotes = listOf("peepoHappy")
        val on = suggestions(forgiving, emotes) { listOf("Johnson") }
        assertEquals(listOf("peepoHappy"), on.offered("hi peepoHapy"))
        assertEquals("the text stays as typed", "hi peepoHapy", composer.input.text)
        assertEquals(listOf("@Johnson"), on.offered("@jonhson"))
        assertEquals(listOf("@Johnson"), on.offered("jonhson"))
        assertEquals(listOf("peepoHappy"), on.offered("/me peepoHapy"))
        assertEquals(listOf("peepoHappy"), on.offered("<3 peepoHapy"))

        val off = suggestions(Settings(), emotes) { listOf("Johnson") }
        for (text in listOf("peepoHapy", "@jonhson")) assertEquals(text, emptyList<String>(), off.offered(text))
    }

    @Test fun aTypoOffersOnlyTheKindsTurnedOn() {
        val names = suggestions(forgiving.copy(emoteSuggestions = false), listOf("Johnsen")) { listOf("Johnson") }
        assertEquals(listOf("@Johnson"), names.offered("Johnsxn"))
        val emotes = suggestions(forgiving.copy(userSuggestions = false), listOf("Johnsen")) { listOf("Johnson") }
        assertEquals(listOf("Johnsen"), emotes.offered("Johnsxn"))
        assertEquals("only names after an @", emptyList<String>(), emotes.offered("@Johnsxn"))
    }

    @Test fun aTypoOffersThreeAtMostAndOnlyWhenNothingElseFits() {
        val input = suggestions(forgiving, listOf("Sadge", "Madge")) { listOf("Badge", "Cadge", "Ladger") }
        assertEquals(listOf("Madge", "Sadge", "@Badge"), input.offered("xadge"))
        assertEquals("one that fits", listOf("@Ladger"), input.offered("ladge"))
    }

    @Test fun aCommandNeverOffersWhoIsOneLetterOff() {
        for (role in listOf(ChatRole.Broadcaster, ChatRole.Viewer)) {
            val input = suggestions(forgiving, listOf("Johnsen"), role) { listOf("Johnson") }
            val commands = TwitchCommands.ALL.map { "/${it.name}" }.filter { it != "/me" } + listOf("/unknown", " /ban", "!ban", "\$timeout")
            for (command in commands) for (name in listOf("jonhson", "@jonhson", "x @jonhson")) {
                assertEquals("$command $name", emptyList<String>(), input.offered("$command $name"))
            }
        }
        val input = suggestions(forgiving) { listOf("Johnson") }
        assertEquals("spelled right", 1, input.offered("/ban john").size)
        picture.open(listOf(Picture(File("photo.jpg"), "image/jpeg")), "room", null)
        for ((text, offered) in listOf("@jonhson" to 1, "!ban @jonhson" to 0)) {
            input.onPictureTextChange(typed(text))
            scope.runCurrent()
            assertEquals(text, offered, picture.suggestions.size)
        }
    }

    private object NoSending : Outbox, PictureOutbox {
        override val account = "me"
        override fun slowSeconds(channel: String) = 0
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = error("Unexpected send")
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, account: String?) = error("Unexpected send")
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = error("Unexpected upload")
        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
        override suspend fun report(result: SendResult) = Unit
        override fun discard(picture: Picture) = Unit
    }
}
