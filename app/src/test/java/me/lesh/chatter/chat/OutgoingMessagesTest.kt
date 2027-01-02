package me.lesh.chatter.chat

import android.content.ContextWrapper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Account
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages going out: as which account, how fast, how often, and what happens without an answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutgoingMessagesTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val settings = MutableStateFlow(Settings())
    private val buffers = MessageBuffers(scope, dispatcher, settings)
    private val rooms = Rooms()
    private val chatters = ChatterRegistry()
    private val builder = MessageBuilder(
        object : EmoteSource {
            override fun lookup(channelId: String?, word: String): Emote? = null
            override fun lookupOwnTwitch(channelId: String?, word: String): Emote? =
                if (word == "Kappa") Emote("Kappa", "25", "k", EmoteProvider.Twitch) else null
        },
        { _, _, _ -> emptyList() },
        chatters,
    )

    private val notices = object : ChatNotices by NoNotices {
        override fun notConfirmed() = "Not confirmed."
        override fun nicknameInCommand(nickname: String, logins: List<String>) = "$nickname is $logins"
    }

    private val stats = object : ChatStats by NoStats {
        val sent = mutableListOf<String>()
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) {
            sent += "$channel ${emotes.map { it.name }} ${people.map { it.login }}"
        }
    }

    /** Echo ids Twitch never answered and that were given up on. */
    private val givenUp = mutableListOf<String>()

    private val incoming = IncomingMessages(
        builder, buffers, rooms, ChatWindows(), chatters, notices, stats,
        state = { ChatSnapshot(login = "lukas") },
        accountOf = { null },
        onMention = { _, _, _ -> },
        onWhisper = { _, _ -> },
        onRoomFound = {},
        onRefused = { _, echoId -> givenUp += echoId },
        now = { scope.testScheduler.currentTime },
    )

    /** What went out, as "<time> <channel> <text>". */
    private inner class Connection : ChatConnection {
        override val confirmedJoins = MutableStateFlow(emptySet<String>())
        val sent = mutableListOf<String>()
        var probes = 0
        override val messages = emptyFlow<IrcMessage>()
        override val state = MutableStateFlow(ConnectionState.Connected)
        override fun join(channel: String) = Unit
        override fun part(channel: String) = Unit
        override fun sendMessage(login: String, channel: String, text: String, replyParentId: String?): Boolean {
            sent += "${scope.testScheduler.currentTime} $channel $text"
            return true
        }
        override fun checkAlive() {
            probes++
        }
    }

    private val connection = Connection()
    private var active: Account? = Account("lukas", "1", "token-1", refreshToken = null, expiresAt = Long.MAX_VALUE)

    private val nicknames = NicknameRepository(MemoryStore(), scope.backgroundScope)

    /** The app's own lines, as "<channel> <text>". */
    private val said = mutableListOf<String>()

    private val outgoing: OutgoingMessages = run {
        val twitch = FakeTwitchLogin()
        val context = ContextWrapper(null)
        // Its list is shared for as long as the scope runs, so it ends with the test.
        val blocked = BlockedUsersRepository(twitch.helix, scope.backgroundScope)
        OutgoingMessages(
            irc = connection,
            builder = builder,
            rooms = rooms,
            incoming = incoming,
            buffers = buffers,
            modLog = ModLog(buffers, { _, _ -> null }),
            penalized = PenalizedChatters(),
            chatters = chatters,
            commands = CommandExecutor(context, twitch.helix, twitch.auth, WhisperSender(context, twitch.helix, twitch.auth), blocked),
            settings = settings,
            notices = notices,
            nicknames = nicknames::stored,
            account = { active },
            say = { channel, text, _ -> said += "$channel $text" },
            pinChanged = {},
            scope = scope,
            worker = dispatcher,
            elapsed = { scope.testScheduler.currentTime },
        )
    }

    private suspend fun send(channel: String, text: String, account: String? = "1", sendId: String = text) =
        outgoing.send(channel, text, replyTo = null, sendId = sendId, asAccount = account)

    /** IRC has no line breaks: the connection sends a space for each, which is what everybody else reads. */
    @Test
    fun severalLinesShowAsTheyWentOut() = scope.runTest {
        buffers.open("forsen")
        send("forsen", "Rules:\nKappa\nhttps://example.com\nbe nice")
        val shown = buffers.newest(1).single()
        assertEquals(1, shown.segments.filterIsInstance<Segment.EmoteSeg>().size)
        assertEquals(listOf("https://example.com"), shown.segments.filterIsInstance<Segment.Link>().map { it.url })
        assertEquals("Rules: Kappa https://example.com be nice", shown.text)
    }

    @Test
    fun aMessageIsCountedWithItsEmotesAndPeopleOnceTwitchTookIt() = scope.runTest {
        buffers.open("forsen")
        send("forsen", "Kappa @nymn Kappa")
        assertEquals(emptyList<String>(), stats.sent)
        incoming.handle(IrcMessage.parse("@id=real :tmi.twitch.tv USERSTATE #forsen")!!)
        assertEquals(listOf("forsen [Kappa] [nymn]"), stats.sent)
    }

    @Test
    fun aMessageGoesOutOnlyAsTheAccountItWasWrittenAs() = scope.runTest {
        assertEquals(SendResult.NotConnected, send("forsen", "hello", account = "2"))
        assertEquals(SendResult.NotConnected, send("forsen", "hello", account = null))
        active = null
        assertEquals(SendResult.NotConnected, send("forsen", "hello"))
        assertEquals(emptyList<String>(), connection.sent)
        assertEquals(SendResult.Empty, send("forsen", "  "))
    }

    @Test
    fun aViewersMessagesInOneChannelGoOutASecondApart() = scope.runTest {
        val first = async { send("forsen", "one") }
        val second = async { send("forsen", "two") }
        val elsewhere = async { send("xqc", "three") }
        assertEquals(listOf(SendResult.Ok, SendResult.Ok, SendResult.Ok), listOf(first, second, elsewhere).map { it.await() })

        assertEquals(listOf("0 forsen one", "0 xqc three", "1000 forsen two"), connection.sent.sorted())
    }

    @Test
    fun aModeratorIsNotKeptWaiting() = scope.runTest {
        rooms.onUserState("forsen", mapOf("badges" to "moderator/1"))
        send("forsen", "one")
        send("forsen", "two")

        assertEquals(listOf("0 forsen one", "0 forsen two"), connection.sent)
    }

    @Test
    fun aViewerSendsTwentyMessagesIn30Seconds() = scope.runTest {
        repeat(20) { assertEquals(SendResult.Ok, send("channel$it", "hi")) }
        assertEquals(SendResult.RateLimited, send("channel20", "hi"))
        assertEquals(20, connection.sent.size)

        advanceTimeBy(30_001)
        assertEquals(SendResult.Ok, send("channel21", "hi"))
    }

    @Test
    fun aRepeatIsChangedOnlyWhenTheUserAllowsIt() = scope.runTest {
        send("forsen", "same", sendId = "a")
        send("forsen", "same", sendId = "b")
        settings.value = Settings(sendRepeats = true)
        send("forsen", "same", sendId = "c")
        send("forsen", "same", sendId = "d")

        val texts = connection.sent.map { it.substringAfter("forsen ") }
        assertEquals(listOf("same", "same"), texts.take(2))
        assertNotEquals("same", texts[2])
        assertEquals(RepeatedMessages.vary("same"), texts[2])
        assertEquals("it differs from the one before it, which is all Twitch compares", "same", texts[3])
    }

    @Test
    fun aRepeatAtTheFullLengthGoesOutAsItIs() = scope.runTest {
        settings.value = Settings(sendRepeats = true)
        val longest = "a".repeat(SendLimits.MAX_LENGTH)
        send("forsen", longest, sendId = "a")
        send("forsen", longest, sendId = "b")
        assertEquals(listOf(longest, longest), connection.sent.map { it.substringAfter("forsen ") })
    }

    @Test
    fun meGoesOutAsAnAction() = scope.runTest {
        send("forsen", "/me waves")
        send("xqc", "/Me waves")
        assertEquals(listOf("0 forsen \u0001ACTION waves\u0001", "0 xqc \u0001ACTION waves\u0001"), connection.sent)
    }

    @Test
    fun aCommandFromAJapaneseKeyboardStaysOutOfTheChat() = scope.runTest {
        for (command in listOf("／ban　troll　spam", "／w friend see you", "／timeout　troll")) {
            try {
                send("forsen", command)
            } catch (_: NullPointerException) {
                // It ran as a command: without a phone there is no text for its answer.
            }
        }
        assertEquals(emptyList<String>(), connection.sent)

        send("forsen", "／me　waves")
        send("xqc", "／(^o^)＼")
        assertEquals(listOf("0 forsen \u0001ACTION waves\u0001", "0 xqc ／(^o^)＼"), connection.sent)
    }

    @Test
    fun aLineBreakEndsACommandsNameToo() = scope.runTest {
        for (command in listOf("／ban\ntroll", "／ban\r\ntroll", "／w\nfriend see you", "/ban\ntroll")) {
            try {
                send("forsen", command)
            } catch (_: NullPointerException) {
                // It ran as a command: without a phone there is no text for its answer.
            }
        }
        assertEquals(emptyList<String>(), connection.sent)

        send("forsen", "/me\nwaves")
        send("xqc", "／me\nwaves")
        send("nymn", "／(^o^)＼\nhi")
        assertEquals(
            listOf("0 forsen \u0001ACTION waves\u0001", "0 xqc \u0001ACTION waves\u0001", "0 nymn ／(^o^)＼ hi"),
            connection.sent,
        )
    }

    /** Whether [command] got past the nicknames, to the executor. */
    private suspend fun runs(command: String): Boolean = try {
        val before = said.size
        val result = send("forsen", command)
        assertEquals(command, SendResult.CommandError, result)
        assertEquals(command, before + 1, said.size)
        false
    } catch (_: NullPointerException) {
        // Without a phone there is no text for its answer.
        true
    }

    @Test
    fun aNicknameInACommandHitsNobody() = scope.runTest {
        nicknames.set("xx_4nn4_xx", "Anna")
        val onSomeone = listOf(
            "w", "whisper", "ban", "unban", "timeout", "untimeout", "warn", "monitor", "unmonitor", "restrict",
            "unrestrict", "shoutout", "mod", "unmod", "vip", "unvip", "raid", "block", "unblock",
        )
        for (command in onSomeone) assertFalse(command, runs("/$command @anna 600 spam"))
        assertEquals(setOf("forsen Anna is [xx_4nn4_xx]"), said.toSet())
        assertFalse(runs("／ban　Anna　spam"))
        assertTrue(runs("/ban xx_4nn4_xx"))
        assertTrue(runs("/ban annabelle Anna"))
        assertTrue("about no person", runs("/marker Anna"))
    }

    @Test
    fun aNicknameThatIsAUsernameInThisChatMeansThatPerson() = scope.runTest {
        nicknames.set("xx_4nn4_xx", "Anna")
        nicknames.set("forsen", "Forsen")
        chatters.remember("xqc", "anna", "Anna", null)
        assertFalse("seen in another chat", runs("/ban Anna"))
        chatters.remember("forsen", "anna", "Anna", null)
        assertTrue(runs("/ban Anna"))
        assertTrue("their own username", runs("/ban Forsen"))
    }

    @Test
    fun aNicknameOfSeveralWordsIsFoundWhole() = scope.runTest {
        nicknames.set("xx_4nn4_xx", "Anna")
        nicknames.set("maria_2", "Anna  Maria")
        nicknames.set("maria_3", "anna maria")
        chatters.remember("forsen", "anna", "Anna", null)
        assertFalse(runs("/timeout Anna Maria 600"))
        assertEquals("forsen Anna Maria is [maria_2, maria_3]", said.last())
        assertTrue(runs("/timeout Anna 600"))
        assertTrue(runs("/ban Anna Marias friend"))
    }

    @Test
    fun aRepeatedActionFromAJapaneseKeyboardIsChangedInItsText() = scope.runTest {
        settings.value = Settings(sendRepeats = true)
        send("forsen", "／me　waves hello", sendId = "a")
        send("forsen", "／me　waves hello", sendId = "b")
        assertEquals(
            listOf("\u0001ACTION waves hello\u0001", "\u0001ACTION waves  hello\u0001"),
            connection.sent.map { it.substringAfter("forsen ") },
        )
    }

    @Test
    fun aMessageTwitchDoesNotAnswerIsCheckedOnAndThenGivenUp() = scope.runTest {
        send("forsen", "hello", sendId = "hello-id")
        advanceTimeBy(OutgoingMessages.PROBE_AFTER_MS - 1)
        runCurrent()
        assertEquals(0, connection.probes)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, connection.probes)
        assertEquals(emptyList<String>(), givenUp)

        advanceTimeBy(OutgoingMessages.GIVE_UP_AFTER_MS)
        runCurrent()
        assertEquals(listOf(MessageBuilder.OWN_ID_PREFIX + "hello-id"), givenUp)
    }
}
