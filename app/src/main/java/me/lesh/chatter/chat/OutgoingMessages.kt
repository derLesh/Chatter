package me.lesh.chatter.chat

import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.auth.Account
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.util.RateLimiter

/**
 * What the user sends: messages, with Twitch's limits kept and their echo shown until Twitch
 * confirms them, and commands, with a line in the chat saying how they went. Everything here runs
 * on [worker], the chat's one thread, so no other send gets between a check and what follows it.
 */
internal class OutgoingMessages(
    private val irc: ChatConnection,
    private val builder: MessageBuilder,
    private val rooms: Rooms,
    private val incoming: IncomingMessages,
    private val buffers: MessageBuffers,
    private val modLog: ModLog,
    private val penalized: PenalizedChatters,
    private val chatters: ChatterRegistry,
    private val execute: suspend (command: ChatCommand, channelId: String?, account: Account?, isBanned: (login: String) -> Boolean) -> CommandOutcome,
    private val settings: StateFlow<Settings>,
    /** By lowercase login. */
    private val nicknames: suspend () -> Map<String, String>,
    /** The active account; a message goes out as the account it was written as or not at all. */
    private val account: () -> Account?,
    /** Puts a line of the app's own into a channel's chat, with [link] after the text. */
    private val say: (channel: String, text: String, link: String?) -> Unit,
    /** Twitch announces no pin, so the pin bar asks again after one was set or taken off. */
    private val pinChanged: suspend (channel: String) -> Unit,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    /**
     * What sending is timed by. Not the phone's clock: set back, sending would wait for as long as
     * the jump.
     */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    // State touched only on `worker`

    /** Per channel, the last line as it went out and when; see [RepeatedMessages]. */
    private val lastSent = HashMap<String, Pair<String, Long>>()
    private val rateLimiter = RateLimiter(30_000)
    /** Per channel, when the next message of a viewer may go out. */
    private val nextSendAt = HashMap<String, Long>()

    /**
     * [sendId] names this send in a [Refusal], so whoever sent it can tell a refusal of theirs from
     * one of another message in the same channel. [asAccount] is the user id it was written as: it
     * goes out as that account or not at all, even if the user switches while it waits. [onSent] gets
     * what Twitch will answer to a message; a command has Twitch's answer in its result.
     */
    suspend fun send(
        channel: String,
        input: String,
        replyTo: ChatItem?,
        sendId: String,
        asAccount: String?,
        onSent: (Deferred<TwitchAnswer>) -> Unit = {},
    ): SendResult =
        withContext(worker) {
            val typed = input.trim()
            if (typed.isEmpty()) return@withContext SendResult.Empty
            // A guest connection is read-only, and every command needs a login.
            val sender = account()?.takeIf { it.userId == asAccount } ?: return@withContext SendResult.NotConnected
            CommandParser.parse(typed)?.let { command ->
                // Twitch would take the nickname for the username of a stranger.
                val nickname = CommandParser.nicknameIn(typed, nicknames())
                if (nickname != null && chatters.find(channel, nickname.name) == null) {
                    return@withContext SendResult.NicknameInCommand(nickname.logins)
                }
                return@withContext if (executeAndReport(channel, command, sender).worked) SendResult.Ok else SendResult.CommandError
            }

            // IRC has no line breaks: everybody else reads a space for each, and so does the user.
            val text = typed.replace(LINE_BREAK, " ")

            // Twitch ignores a viewer's second message within a second in one channel, e.g. two planned
            // messages due at once, so each send waits for the next free second there. The worker is one
            // thread, so no other send takes the same second while this one waits.
            if (!rooms.isPrivileged(channel)) {
                val slot = maxOf(elapsed(), nextSendAt[channel] ?: 0L)
                nextSendAt[channel] = slot + CHANNEL_SEND_INTERVAL_MS
                delay(slot - elapsed())
            }

            val now = elapsed()
            val (previous, previousAt) = lastSent[channel] ?: (null to 0L)
            // Mods, VIPs and the broadcaster may repeat themselves anyway.
            val varied = settings.value.sendRepeats && !rooms.isPrivileged(channel) &&
                RepeatedMessages.isRepeat(text, previous, now - previousAt)
            // At the full length Twitch would cut off what makes it different.
            val outgoing = text.takeUnless { varied } ?: RepeatedMessages.vary(text).takeIf { SendLimits.length(it) <= SendLimits.MAX_LENGTH } ?: text

            val state = rooms.userState(channel)
            if (!rateLimiter.hasRoom(now, if (rooms.isPrivileged(channel)) 100 else 20)) {
                return@withContext SendResult.RateLimited
            }

            val replyParent = replyTo?.takeIf { it.canReply && !it.id.startsWith(MessageBuilder.OWN_ID_PREFIX) }
            if (!irc.sendMessage(sender.login, channel, wire(outgoing), replyParent?.id)) return@withContext SendResult.NotConnected
            // Only what went out counts towards Twitch's limit.
            rateLimiter.record(now)

            lastSent[channel] = outgoing to now
            val reply = replyParent?.let {
                // Twitch files the answer under the parent's conversation; the echo does the same.
                ReplyInfo(it.id, it.login.orEmpty(), it.displayName.orEmpty(), it.text, threadId = it.reply?.threadId ?: it.id, parentColor = it.color)
            }
            // Shown as typed: the extra space is only for Twitch.
            val echo = builder.buildOwn(
                channel, wire(text), state, sender.login, sender.userId, rooms.id(channel), reply,
                // An answered message restored with its draft has no segments; the quote is built from its text.
                replyParent?.segments?.ifEmpty { null },
                timestamp = incoming.ownTimestamp(channel),
                id = MessageBuilder.OWN_ID_PREFIX + sendId,
            )
            onSent(incoming.sent(echo))
            awaitConfirmation(echo)
            SendResult.Ok
        }

    /**
     * Runs a moderation command (e.g. from the message actions) as [asAccount] only, and reports the
     * result in the chat.
     */
    fun runCommand(channel: String, command: ChatCommand, asAccount: Account?): Deferred<CommandOutcome> =
        scope.async(worker) {
            val outcome = executeAndReport(channel, command, asAccount)
            if (command is ChatCommand.Pin || command is ChatCommand.Unpin) scope.launch { pinChanged(channel) }
            outcome
        }

    private suspend fun executeAndReport(channel: String, command: ChatCommand, account: Account?): CommandOutcome {
        val asked = System.currentTimeMillis()
        val given = penalized.given.asking(channel, command)
        val outcome = execute(command, rooms.id(channel), account) { login -> penalized.isBanned(channel, login) }
        when {
            given == null -> Unit
            outcome.worked -> penalized.given.worked(given)
            else -> penalized.given.refused(given)
        }
        // Another mod's ban can arrive before Twitch's answer to the user's timeout, and is the later one.
        if (outcome.worked && given?.replacedBy?.value == null) remember(channel, command)
        report(channel, command, outcome, asked)
        return outcome.copy(given = given.takeIf { outcome.worked })
    }

    /**
     * Twitch answers a sent message within a second. Without an answer the connection may have died
     * unnoticed, which the socket only reports once it tries to read, so it is asked; a little later
     * the message is given up on.
     */
    private fun awaitConfirmation(echo: ChatItem) = scope.launch(worker) {
        delay(PROBE_AFTER_MS)
        if (!incoming.isUnconfirmed(echo.channel, echo.id)) return@launch
        irc.checkAlive()
        delay(GIVE_UP_AFTER_MS - PROBE_AFTER_MS)
        incoming.expire(echo.channel, echo.id)
    }

    private fun wire(text: String): String =
        if (CommandParser.isAction(text)) "$CTCP_ACTION${text.substring(4)}$CTCP_END" else text

    /**
     * The command's result as a line in the chat. For a timeout, ban or clear that worked, IRC's
     * CLEARCHAT says it a moment later and the mod log names who did it; only if neither came, e.g.
     * while IRC rejoins after a network change, is the command's own line shown. A deleted message
     * that EventSub names the mod on needs no line either, nor an unban or a warning EventSub
     * reports. [asked] is when the command went out, epoch millis: CLEARCHAT can arrive before
     * Helix's answer.
     */
    private fun report(channel: String, command: ChatCommand, outcome: CommandOutcome, asked: Long) {
        fun say() = say(channel, outcome.text, outcome.link)
        if (!outcome.worked) return say()
        val reported: () -> Boolean = when {
            command is ChatCommand.Timeout -> { -> modLog.saidSince(channel, command.user, timeout = true, since = asked) }
            command is ChatCommand.Ban -> { -> modLog.saidSince(channel, command.user, timeout = false, since = asked) }
            command == ChatCommand.Clear -> { -> modLog.saidSince(channel, null, timeout = false, since = asked) }
            // Only EventSub tells of an unban or a warning and names who deleted a message, so
            // without its scopes the line comes at once.
            !EventSubPlan.readsModeration(account()?.scopes) -> return say()
            command is ChatCommand.Unban -> { -> modLog.liftedSince(channel, command.user, since = asked) }
            command is ChatCommand.Warn -> { -> modLog.warnedSince(channel, command.user, since = asked) }
            command is ChatCommand.Delete -> { -> buffers.findLast(channel) { it.id == command.messageId }?.deletedBy != null }
            else -> return say()
        }
        scope.launch(worker) {
            delay(CONFIRMATION_FALLBACK_MS)
            if (!reported()) say()
        }
    }

    /**
     * What a command that worked did to someone's timeout or ban. IRC and EventSub say it too, but
     * IRC may be rejoining, and an unban only EventSub reports, with scopes the user may not have.
     */
    private fun remember(channel: String, command: ChatCommand) {
        when (command) {
            is ChatCommand.Timeout -> penalized.timedOut(channel, command.user, command.seconds.toLong())
            is ChatCommand.Ban -> penalized.banned(channel, command.user)
            is ChatCommand.Unban -> penalized.lifted(channel, command.user)
            else -> Unit
        }
    }

    companion object {
        private val LINE_BREAK = Regex("\\r\\n|[\\r\\n]")

        /** IRC and EventSub report a command within a second; this leaves room for a slow network. */
        private const val CONFIRMATION_FALLBACK_MS = 5_000L

        /** Twitch's least time between two messages of a viewer in one channel. */
        const val CHANNEL_SEND_INTERVAL_MS = 1_000L

        /** How long a sent message waits for Twitch before the connection is checked. */
        const val PROBE_AFTER_MS = 3_000L

        /**
         * How long a sent message waits for Twitch before it counts as lost. Inside the 10 seconds
         * in which the input and the planned messages still take a refused message back.
         */
        const val GIVE_UP_AFTER_MS = 8_000L

        private const val CTCP_ACTION = "\u0001ACTION "
        private const val CTCP_END = "\u0001"
    }
}
