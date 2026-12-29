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
import me.lesh.chatter.chat.ChatCommand
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.chat.KnownChatter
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
    private val picture = PictureSender(scope, NoSending) { }
    private val bots = object : BotLists {
        override suspend fun inChannel(bot: Bot, login: String) = error("No bots enabled")
        override suspend fun everywhere(bot: Bot) = error("No bots enabled")
    }

    private fun suggestions(people: List<KnownChatter> = emptyList(), chatters: suspend (String) -> List<String>) = InputSuggestions(
        scope,
        composer,
        picture,
        words = WordSuggestions(
            settings = MutableStateFlow(Settings(mentionWithAt = false)),
            emotesFor = { emptyList() },
            namesIn = { channel -> chatters(channel!!) },
            emoji = { emptyList() },
            rememberEmote = {},
        ),
        chattersIn = { people },
        botCommands = BotCommands(bots, BotListFiles(File("unused")), scope, botsOn = { emptySet() }),
        twitchCommands = TwitchCommands { "Description" },
        roleIn = { ChatRole.Broadcaster },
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

    private val sharedName = listOf(
        KnownChatter("daniel", "다니엘", null),
        KnownChatter("daniel_two", "다니엘", null),
        KnownChatter("forsen", "Forsen", null),
    )

    private fun offeredFor(input: InputSuggestions, text: String): List<Suggestion.ArgumentSuggestion> {
        input.onInputChange(typed(text))
        scope.runCurrent()
        return input.suggestions.map { it as Suggestion.ArgumentSuggestion }
    }

    @Test fun aCommandNamesSomeoneByLoginAndSaysWhoThatIs() {
        val input = suggestions(sharedName) { listOf("다니엘", "Forsen") }
        for (command in listOf("w", "ban", "unban", "timeout", "untimeout", "warn", "monitor", "unmonitor", "restrict", "unrestrict", "shoutout", "mod", "unmod", "vip", "unvip", "raid", "block", "unblock")) {
            val offered = offeredFor(input, "/$command ")
            assertEquals(command, listOf("daniel", "daniel_two", "Forsen"), offered.map { it.value })
            assertEquals(command, listOf("다니엘 (daniel)", "다니엘 (daniel_two)", "Forsen"), offered.map { it.shown })
        }
    }

    @Test fun theOneOfferedForACommandIsTheOneItRunsOn() {
        val input = suggestions(sharedName) { listOf("다니엘", "Forsen") }
        input.applySuggestion(offeredFor(input, "/timeout 다니")[1])
        assertEquals(ChatCommand.Timeout("daniel_two", 600, null), CommandParser.parse(composer.input.text + "10m"))
        input.applySuggestion(offeredFor(input, "/ban @dan").first())
        assertEquals("/ban @daniel ", composer.input.text)
    }

    @Test fun aMentionPutIntoACommandNamesTheLogin() {
        val input = suggestions(sharedName) { listOf("다니엘") }
        offeredFor(input, "/timeout ")
        input.insertMention("다니엘", "daniel")
        scope.runCurrent()
        assertEquals("/timeout @daniel ", composer.input.text)
        input.onInputChange(typed("/w daniel hi"))
        scope.runCurrent()
        input.insertMention("다니엘", "daniel")
        assertEquals("/w daniel hi @다니엘 ", composer.input.text)
    }

    @Test fun applyingANameKeepsAnExplicitAtSignAndTheRestOfTheText() {
        val input = suggestions { listOf("Alice") }
        input.onInputChange(TextFieldValue("Hi @al there", TextRange(6)))
        scope.runCurrent()
        input.applySuggestion(input.suggestions.single())
        assertEquals(typed("Hi @Alice ").selection, composer.input.selection)
        assertEquals("Hi @Alice there", composer.input.text)
    }

    @Test fun aJapaneseKeyboardGetsCommandsAndTheirArguments() {
        val input = suggestions { emptyList() }
        input.onInputChange(typed("／timeo"))
        scope.runCurrent()
        assertEquals(listOf("timeout"), input.suggestions.map { (it as Suggestion.CommandSuggestion).command.name })

        input.onInputChange(typed("／timeout　alice　1"))
        scope.runCurrent()
        assertTrue(input.argumentHint != null)
        input.applySuggestion(input.suggestions.first { it == Suggestion.ArgumentSuggestion("1h") })
        assertEquals("／timeout　alice　1h ", composer.input.text)
    }

    @Test fun aWideSlashInAMessageStillOffersNames() {
        val input = suggestions { listOf("／Alice") }
        input.onInputChange(typed("／al"))
        scope.runCurrent()
        assertEquals(listOf(Suggestion.UserSuggestion("／Alice")), input.suggestions)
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

    private object NoSending : Outbox, PictureOutbox {
        override val account = "me"
        override fun slowSeconds(channel: String) = 0
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = error("Unexpected send")
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = error("Unexpected upload")
        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
        override suspend fun report(result: SendResult) = Unit
        override fun discard(picture: Picture) = Unit
    }
}
