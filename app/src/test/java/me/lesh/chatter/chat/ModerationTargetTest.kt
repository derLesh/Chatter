package me.lesh.chatter.chat

import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.auth.Account
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.ui.ChatModeration
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

/** Whom a timeout, ban or unban hits, from the line in the chat to the request Twitch gets. */
class ModerationTargetTest {
    /** Whom Twitch finds under a login now. */
    private val accounts = ConcurrentHashMap(mapOf("viewer" to "5"))
    private val twitch = FakeTwitchLogin { request ->
        when (request.url.encodedPath) {
            "/helix/users" -> {
                val login = request.url.queryParameter("login").orEmpty()
                val found = accounts[login]?.let { """{"id":"$it","login":"$login","display_name":"$login"}""" }
                """{"data":[${found.orEmpty()}]}"""
            }
            "/helix/moderation/bans" -> "{}"
            else -> null
        }
    }
    private val mod = Account("user1", "1", "token-1", refreshToken = null, expiresAt = Long.MAX_VALUE, scopes = setOf("moderator:manage:banned_users"))
    private val builder = MessageBuilder(
        object : EmoteSource {
            override fun lookup(channelId: String?, word: String): Emote? = null
            override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
        },
        { _, _, _ -> emptyList() },
    )

    private fun line(raw: String) = builder.build(IrcMessage.parse(raw)!!, "user1", CHANNEL_ID, MentionMatcher("user1", emptyList()))!!

    private fun message(login: String = "viewer", tags: String = "user-id=5") =
        line("@id=m1;display-name=$login;$tags :$login!$login@$login.tmi.twitch.tv PRIVMSG #forsen :hi")

    /** Runs [command] with the real executor; its text for the chat needs a phone, so only the requests count. */
    private suspend fun run(command: ChatCommand) {
        val context = ContextWrapper(null)
        val blocked = BlockedUsersRepository(twitch.helix, CoroutineScope(Dispatchers.Unconfined))
        val executor = CommandExecutor(context, twitch.helix, twitch.auth, WhisperSender(context, twitch.helix, twitch.auth), blocked)
        try {
            executor.execute(command, CHANNEL_ID, mod)
        } catch (_: NullPointerException) {
            // No resources outside a phone.
        }
    }

    /** The requests [act] on the user card leads to, as "lookup <login>", "ban <id>" and "unban <id>". */
    private fun requestsOf(act: ChatModeration.() -> Unit): List<String> {
        val commands = mutableListOf<ChatCommand>()
        ChatModeration(
            scope = CoroutineScope(Dispatchers.Unconfined),
            account = { mod },
            run = { _, command, _ ->
                commands += command
                CompletableDeferred(CommandOutcome("", worked = true))
            },
            setStatus = { _, _, _ -> },
            offerUndo = {},
            tell = {},
        ).act()
        return requestsOf(commands.single())
    }

    private fun requestsOf(command: ChatCommand): List<String> = runBlocking {
        if (twitch.auth.account == null) twitch.logIn("1")
        val before = twitch.requests.size
        run(command)
        twitch.requests.drop(before).mapNotNull(::described)
    }

    private fun described(request: Request): String? = when (request.url.encodedPath) {
        "/helix/users" -> "lookup ${request.url.queryParameter("login")}"
        "/helix/moderation/bans" ->
            if (request.method == "DELETE") "unban ${request.url.queryParameter("user_id")}"
            else "ban ${Regex("\"user_id\":\"(.*?)\"").find(Buffer().also { request.body!!.writeTo(it) }.readUtf8())!!.groupValues[1]}"
        else -> null
    }

    @Test
    fun aMessagesAuthorIsNotLookedUp() {
        assertEquals(listOf("ban 5"), requestsOf { ban(message(), reason = null) })
        assertEquals(listOf("ban 5"), requestsOf { timeOut(message(), seconds = 600, reason = null) })
        assertEquals(listOf("unban 5"), requestsOf { liftPenalty(message()) })
    }

    @Test
    fun aTypedCommandIsLookedUpAlsoRightAfterOneFromAMessage() {
        requestsOf { ban(message(), reason = null) }
        accounts["viewer"] = "9"
        assertEquals(listOf("lookup viewer", "ban 9"), requestsOf(CommandParser.parse("/ban viewer")!!))
        assertEquals(listOf("lookup viewer", "ban 9"), requestsOf(CommandParser.parse("/timeout @viewer 10m")!!))
        assertEquals(listOf("lookup viewer", "unban 9"), requestsOf(CommandParser.parse("/unban viewer")!!))
        assertEquals(listOf("lookup nobody"), requestsOf(CommandParser.parse("/ban nobody")!!))
    }

    /** The name went to someone else since the message: only its author may be hit. */
    @Test
    fun aRenamedAuthorIsHitInsteadOfWhoeverHasTheNameNow() {
        val written = message()
        accounts["viewer"] = "9"
        assertEquals(listOf("ban 5"), requestsOf { ban(written, reason = null) })
        accounts.remove("viewer")
        assertEquals(listOf("ban 5"), requestsOf { ban(written, reason = null) })
    }

    @Test
    fun takingABanBackHitsTheSamePerson() {
        val ban = ChatCommand.Ban("viewer", null, "5")
        accounts["viewer"] = "9"
        val undo = ModerationUndo.after("forsen", ban, CommandOutcome("", worked = true), "Viewer", mod)!!
        assertEquals(listOf("unban 5"), requestsOf(undo.command))

        val typed = ModerationUndo.after("forsen", ban.copy(userId = null), CommandOutcome("", worked = true), "Viewer", mod)!!
        assertEquals(listOf("lookup viewer", "unban 9"), requestsOf(typed.command))
    }

    /** `source-` tags name the partner channel and its message, never another person. */
    @Test
    fun aSharedChatMessageHitsItsAuthorNotThePartnerChannel() {
        val shared = message(tags = "room-id=$CHANNEL_ID;source-room-id=77;source-id=m0;user-id=5")
        assertEquals("77", shared.sourceRoomId)
        assertEquals(listOf("ban 5"), requestsOf { ban(shared, reason = null) })
    }

    @Test
    fun aGiftedSubHitsWhoGaveIt() {
        val gift = line(
            "@id=n1;login=viewer;display-name=Viewer;msg-id=subgift;msg-param-recipient-id=8;" +
                "msg-param-recipient-user-name=lucky;user-id=5;system-msg=gift :tmi.twitch.tv USERNOTICE #forsen",
        )
        assertEquals("viewer", gift.login)
        assertEquals(listOf("ban 5"), requestsOf { ban(gift, reason = null) })
    }

    @Test
    fun aMessageWithoutAnIdIsLookedUp() {
        for (tags in listOf("mod=0", "user-id=")) {
            assertEquals(tags, listOf("lookup viewer", "ban 5"), requestsOf { ban(message(tags = tags), reason = null) })
        }
    }

    /** The answer names the message's author, not who wrote what it answers. */
    @Test
    fun anAnsweredMessageDoesNotTakeOverTheAnswersId() {
        val answer = message(
            login = "other",
            tags = "user-id=6;reply-parent-msg-id=m0;reply-parent-user-login=viewer;reply-parent-display-name=Viewer;" +
                "reply-parent-user-id=5;reply-parent-msg-body=hello",
        )
        assertEquals(listOf("ban 6"), requestsOf { ban(answer, reason = null) })
        assertEquals(listOf("lookup viewer", "ban 5"), requestsOf { ban(answer.answered()!!, reason = null) })
    }

    @Test
    fun linesWithoutAnAuthorAndTheOwnEchoCarryNoId() {
        val notice = line("@msg-id=slow_on :tmi.twitch.tv NOTICE #forsen :This room is now in slow mode.")
        assertNull(notice.login)
        assertNull(notice.userId)
        val nameless = line("@id=m1;user-id=5 PRIVMSG #forsen :hi")
        assertEquals("", nameless.login)
        assertNull(nameless.userId)
        val echo = builder.buildOwn("forsen", "hi", mapOf("user-id" to "1"), "user1", "1", CHANNEL_ID, reply = null)
        assertNull(echo.userId)
    }

    private companion object {
        const val CHANNEL_ID = "40"
    }
}
