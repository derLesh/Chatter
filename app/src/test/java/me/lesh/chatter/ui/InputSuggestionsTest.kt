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
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadTarget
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

    private fun suggestions(
        settings: Settings = Settings(mentionWithAt = false),
        emotes: List<String> = emptyList(),
        role: ChatRole = ChatRole.Broadcaster,
        people: List<KnownChatter> = emptyList(),
        nicknames: Map<String, String> = emptyMap(),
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
        chattersIn = { people },
        nicknames = { nicknames },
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
        val input = suggestions(people = sharedName) { listOf("다니엘", "Forsen") }
        for (command in listOf("w", "ban", "unban", "timeout", "untimeout", "warn", "monitor", "unmonitor", "restrict", "unrestrict", "shoutout", "mod", "unmod", "vip", "unvip", "raid", "block", "unblock")) {
            val offered = offeredFor(input, "/$command ")
            assertEquals(command, listOf("daniel", "daniel_two", "Forsen"), offered.map { it.value })
            assertEquals(command, listOf("다니엘 (daniel)", "다니엘 (daniel_two)", "Forsen"), offered.map { it.shown })
        }
    }

    @Test fun theOneOfferedForACommandIsTheOneItRunsOn() {
        val input = suggestions(people = sharedName) { listOf("다니엘", "Forsen") }
        input.applySuggestion(offeredFor(input, "/timeout 다니")[1])
        assertEquals(ChatCommand.Timeout("daniel_two", 600, null), CommandParser.parse(composer.input.text + "10m"))
        input.applySuggestion(offeredFor(input, "/ban @dan").first())
        assertEquals("/ban @daniel ", composer.input.text)
    }

    @Test fun aCommandFindsPeopleByNicknameAndWritesTheirUsername() {
        val people = sharedName + KnownChatter("xx_4nn4_xx", "xX_4nn4_Xx", null)
        val nicknames = mapOf("xx_4nn4_xx" to "Anna", "daniel" to "Anna Maria", "gone" to "Annika", "forsen" to "forsen")
        val input = suggestions(people = people, nicknames = nicknames) { emptyList() }

        val offered = offeredFor(input, "/timeout @ann")
        assertEquals(listOf("@daniel", "@xX_4nn4_Xx", "@gone"), offered.map { it.value })
        assertEquals(listOf("@Anna Maria (daniel)", "@Anna (xX_4nn4_Xx)", "@Annika (gone)"), offered.map { it.shown })
        assertEquals(listOf("Anna (xX_4nn4_Xx)"), offeredFor(input, "/w 4nn4").map { it.shown })
        assertEquals(
            "someone not in the chat only once they are looked for",
            listOf("Anna Maria (daniel)", "다니엘 (daniel_two)", "Forsen", "Anna (xX_4nn4_Xx)"),
            offeredFor(input, "/ban ").map { it.shown },
        )

        input.applySuggestion(offeredFor(input, "/timeout Anna").first { it.shown.startsWith("Anna (") })
        assertEquals("/timeout xX_4nn4_Xx ", composer.input.text)

        val off = suggestions(Settings(userSuggestions = false), people = people, nicknames = nicknames) { emptyList() }
        assertEquals(emptyList<String>(), offeredFor(off, "/ban Anna").map { it.value })
    }

    @Test fun aNicknameOfSeveralWordsIsReplacedWhole() {
        val nicknames = mapOf("daniel" to "Anna Maria", "forsen" to "The  old one")
        val input = suggestions(people = sharedName, nicknames = nicknames) { emptyList() }
        fun picked(text: String): String {
            input.applySuggestion(offeredFor(input, text).single { it.value.removePrefix("@") == "daniel" })
            return composer.input.text
        }
        val onSomeone = TwitchCommands.ALL.filter { it.arguments.firstOrNull()?.namesSomeone == true }.map { it.name }
        for (command in onSomeone) for (typed in listOf("Anna ", "Anna M", "anna  maria")) {
            assertEquals("/$command $typed", "/$command daniel ", picked("/$command $typed"))
        }
        assertEquals("/mod @daniel ", picked("/mod @Anna M"))
        assertEquals("／mod　daniel ", picked("／mod　Anna　M"))
        assertEquals(listOf("Forsen"), offeredFor(input, "/mod the old o").map { it.value })

        input.onInputChange(TextFieldValue("/timeout Anna M 600 spam", TextRange(15)))
        scope.runCurrent()
        input.applySuggestion(input.suggestions.first())
        assertEquals("/timeout daniel 600 spam", composer.input.text)
    }

    @Test fun aCommandForOnePersonOffersNobodyAfterThem() {
        val input = suggestions(people = sharedName, nicknames = mapOf("daniel" to "Anna Maria")) { emptyList() }
        for (command in listOf("mod", "unban", "raid", "block")) {
            assertEquals(command, emptyList<String>(), offeredFor(input, "/$command someone ").map { it.value })
            assertEquals(command, emptyList<String>(), offeredFor(input, "/$command someone M").map { it.value })
        }
    }

    @Test fun aNicknameWithAnAtSignIsFoundAndShownLikeTheOthers() {
        val input = suggestions(people = sharedName, nicknames = mapOf("forsen" to "@Anna", "daniel" to "Hanna")) { emptyList() }
        assertEquals(listOf("@Anna (Forsen)", "@Hanna (daniel)"), offeredFor(input, "/ban @ann").map { it.shown })
    }

    @Test fun aMentionPutIntoACommandNamesTheLogin() {
        val input = suggestions(people = sharedName) { listOf("다니엘") }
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
            val commands = TwitchCommands.ALL.map { "/${it.name}" }.filter { it != "/me" } + listOf("/unknown", " /ban", "／ban", "!ban", "\$timeout")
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

    private object NoSending : QuietOutbox() {
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = error("Unexpected send")
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = error("Unexpected upload")
    }
}
