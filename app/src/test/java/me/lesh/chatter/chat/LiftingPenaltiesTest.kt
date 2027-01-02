package me.lesh.chatter.chat

import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What undo and `/untimeout` send to Twitch when another mod was there too. */
class LiftingPenaltiesTest {
    /** Runs while Twitch works on a lookup or on a ban, timeout or unban. */
    private var duringLookup = {}
    private var duringBan = {}
    private var refuses = false
    private val twitch = FakeTwitchLogin { request ->
        when (request.url.encodedPath) {
            "/helix/users" -> """{"data":[{"id":"5","login":"viewer","display_name":"Viewer"}]}""".also { duringLookup() }
            "/helix/moderation/bans" -> "{}".also { duringBan() }.takeUnless { refuses }
            else -> null
        }
    }
    private val mod = Account("user1", "1", "token-1", refreshToken = null, expiresAt = Long.MAX_VALUE, scopes = setOf("moderator:manage:banned_users"))
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val settings = MutableStateFlow(Settings())
    private val buffers = MessageBuffers(scope, Dispatchers.Unconfined, settings)
    private val rooms = Rooms()
    private val chatters = ChatterRegistry()
    private val builder = MessageBuilder(NoEmotes, { _, _, _ -> emptyList() }, chatters)
    private val penalized = PenalizedChatters()

    private val incoming = IncomingMessages(
        builder, buffers, rooms, ChatWindows(), chatters, NoNotices, NoStats,
        state = { ChatSnapshot(login = mod.login) },
        accountOf = { null },
        onMention = { _, _, _ -> },
        onWhisper = { _, _ -> },
        onRoomFound = {},
        penalized = penalized,
        moderates = { true },
    )

    private object NoConnection : ChatConnection {
        override val confirmedJoins = MutableStateFlow(emptySet<String>())
        override val messages = emptyFlow<IrcMessage>()
        override val state = MutableStateFlow(ConnectionState.Connected)
        override fun join(channel: String) = Unit
        override fun part(channel: String) = Unit
        override fun sendMessage(login: String, channel: String, text: String, replyParentId: String?) = true
        override fun checkAlive() = Unit
    }

    private val outgoing: OutgoingMessages = run {
        val context = ContextWrapper(null)
        val blocked = BlockedUsersRepository(twitch.helix, scope)
        val executor = CommandExecutor(context, twitch.helix, twitch.auth, WhisperSender(context, twitch.helix, twitch.auth), blocked)
        OutgoingMessages(
            irc = NoConnection,
            builder = builder,
            rooms = rooms,
            incoming = incoming,
            buffers = buffers,
            modLog = ModLog(buffers, { _, _ -> null }),
            penalized = penalized,
            chatters = chatters,
            execute = { command, channelId, account, isBanned ->
                val before = asked().size
                try {
                    executor.execute(command, channelId, account, isBanned)
                } catch (_: NullPointerException) {
                    // Its text needs a phone.
                    CommandOutcome("", worked = asked().size > before && !refuses)
                }
            },
            settings = settings,
            nicknames = { emptyMap() },
            account = { mod },
            say = { _, _, _ -> },
            pinChanged = {},
            scope = scope,
            worker = Dispatchers.Unconfined,
            elapsed = { 0 },
        )
    }

    @After
    fun tearDown() = scope.cancel()

    /** What Twitch was asked to do to bans and timeouts, as the HTTP methods. */
    private fun asked() = twitch.requests.filter { it.url.encodedPath == "/helix/moderation/bans" }.map { it.method }

    private fun arrives(raw: String) = incoming.handle(IrcMessage.parse(raw)!!)

    private fun timeoutArrives(seconds: Int) = arrives("@ban-duration=$seconds;target-user-id=5 :tmi.twitch.tv CLEARCHAT #forsen :viewer")

    private fun banArrives() = arrives("@target-user-id=5 :tmi.twitch.tv CLEARCHAT #forsen :viewer")

    /** The undo offered for ten minutes of timeout, or null. */
    private suspend fun timeOut(): ModerationUndo? {
        twitch.logIn("1")
        arrives("@room-id=40 :tmi.twitch.tv ROOMSTATE #forsen")
        val command = ChatCommand.Timeout("viewer", 600, null, "5")
        val outcome = outgoing.runCommand("forsen", command, mod).await()
        return ModerationUndo.after("forsen", command, outcome, "Viewer", mod)
    }

    private suspend fun tapUndo(undo: ModerationUndo) = outgoing.runCommand(undo.channel, undo.command, undo.account).await()

    private suspend fun type(command: String) =
        outgoing.send("forsen", command, replyTo = null, sendId = command, asAccount = "1")

    @Test
    fun undoLiftsTheTimeout() = runBlocking {
        val undo = timeOut()!!
        timeoutArrives(600)
        assertTrue(tapUndo(undo).worked)
        assertEquals(listOf("POST", "DELETE"), asked())
    }

    @Test
    fun undoLeavesABanAnotherModGaveSince() = runBlocking {
        val undo = timeOut()!!
        timeoutArrives(600)
        banArrives()
        assertFalse(tapUndo(undo).worked)
        assertEquals(listOf("POST"), asked())
    }

    @Test
    fun undoLeavesATimeoutAnotherModGaveSince() = runBlocking {
        val undo = timeOut()!!
        timeoutArrives(600)
        timeoutArrives(86_400)
        tapUndo(undo)
        assertEquals(listOf("POST"), asked())
    }

    /** Twitch refuses the user's ban then, as the person is banned already. */
    @Test
    fun undoLeavesABanAnotherModGaveJustBeforeTheUsersOwn() = runBlocking {
        val undo = timeOut()!!
        timeoutArrives(600)
        duringBan = ::banArrives
        refuses = true
        assertEquals(SendResult.CommandError, type("/ban viewer"))
        duringBan = {}
        refuses = false
        assertFalse(tapUndo(undo).worked)
        assertEquals(listOf("POST", "POST"), asked())
    }

    @Test
    fun aBanThatArrivesBeforeTwitchsAnswerLeavesNothingToUndo() = runBlocking {
        duringBan = {
            timeoutArrives(600)
            banArrives()
        }
        assertNull(timeOut())
        assertTrue(penalized.isBanned("forsen", "viewer"))
    }

    @Test
    fun untimeoutEndsATimeoutButLeavesABan() = runBlocking {
        timeOut()
        timeoutArrives(600)
        assertEquals(SendResult.Ok, type("/untimeout viewer"))
        assertEquals(listOf("POST", "DELETE"), asked())

        banArrives()
        assertEquals(SendResult.CommandError, type("/untimeout @Viewer"))
        assertEquals(listOf("POST", "DELETE"), asked())
        assertEquals(SendResult.Ok, type("/unban viewer"))
        assertEquals(listOf("POST", "DELETE", "DELETE"), asked())
    }

    @Test
    fun untimeoutLeavesABanGivenDuringTheLookup() = runBlocking {
        timeOut()
        timeoutArrives(600)
        duringLookup = ::banArrives
        assertEquals(SendResult.CommandError, type("/untimeout viewer"))
        assertEquals(listOf("POST"), asked())
    }

    /** After a start Chatter knows of no timeouts, and they have to end all the same. */
    @Test
    fun untimeoutRunsWhereNothingIsKnown() = runBlocking {
        twitch.logIn("1")
        arrives("@room-id=40 :tmi.twitch.tv ROOMSTATE #forsen")
        assertEquals(SendResult.Ok, type("/untimeout viewer"))
        assertEquals(listOf("DELETE"), asked())
    }

    @Test
    fun theRefusalSaysWhatIsInForce() {
        val given = penalized.given.asking("forsen", ChatCommand.Timeout("viewer", 600, null))!!
        val undo = ChatCommand.Unban("viewer", given = given)
        assertNull(keptText(undo, isBanned = false))
        given.replace(Penalty.TimedOut(0, 1))
        assertEquals(R.string.undo_timed_out_since, keptText(undo, isBanned = false))
        given.replace(Penalty.Banned)
        assertEquals(R.string.undo_banned_since, keptText(undo, isBanned = true))

        val untimeout = ChatCommand.Unban("viewer", timeoutOnly = true)
        assertEquals(R.string.cmd_error_banned, keptText(untimeout, isBanned = true))
        assertNull(keptText(ChatCommand.Unban("viewer"), isBanned = true))
    }
}
