package me.lesh.chatter.chat

import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.stats.TalkedTo
import java.util.UUID

/** The settings as applied to arriving messages; replaced as a whole when they change. */
data class ChatFilters(
    val mentions: MentionMatcher = MentionMatcher("", emptyList()),
    val muted: MuteFilter = MuteFilter(),
    val rules: RuleEngine = RuleEngine(),
    val watchStreaks: Boolean = true,
) {
    /** Whether [item] is left out of the chat, before rules see it. */
    fun hides(item: ChatItem): Boolean = muted.mutes(item) || (item.watchStreak != null && !watchStreaks)
}

/**
 * Handles what Twitch sends, one message at a time on the chat worker: build it, apply the mute
 * list and rules, put it in its channel, and notify the callbacks. State lives in [MessageBuffers],
 * [Rooms] and [ChatterRegistry].
 */
class IncomingMessages(
    private val builder: MessageBuilder,
    private val buffers: MessageBuffers,
    private val rooms: Rooms,
    private val windows: ChatWindows,
    private val chatters: ChatterRegistry,
    private val notices: ChatNotices,
    private val stats: ChatStats,
    private val filters: () -> ChatFilters,
    private val selfLogin: () -> String,
    /** The user id of the account on the phone with this login; null for one that is gone. */
    private val accountOf: (login: String) -> String?,
    /**
     * A mention, whether its channel was on screen, and the user id of the account it was matched
     * for (null when that account is gone).
     */
    private val onMention: (item: ChatItem, watched: Boolean, owner: String?) -> Unit,
    /**
     * A whisper with its [InboxWhisper.owner] set, and whether the whisper tab was in front.
     */
    private val onWhisper: (whisper: InboxWhisper, watched: Boolean) -> Unit,
    /**
     * A channel reported its Twitch id for the first time; its emotes and badges can be fetched.
     */
    private val onRoomFound: (channelId: String) -> Unit,
    /** See [SharedChats]. */
    private val sharedChats: SharedChats = SharedChats(),
    /** A channel started sharing its chat. */
    private val onSharedChatStarted: (channel: String) -> Unit = {},
    /** Shared Chat partners whose messages arrived before they were known. */
    private val onPartnersFound: (ids: List<String>) -> Unit = {},
    /** Twitch refused the message the user sent in [channel] under the temporary id [echoId]. */
    private val onRefused: (channel: String, echoId: String) -> Unit = { _, _ -> },
    /** A message entered for a channel point reward arrived; see [RewardNames.seen]. */
    private val onReward: (rewardId: String, channelId: String?) -> Unit = { _, _ -> },
    /** Twitch took a message of the user's, with the Twitch ids of the account it went out as and of the channel. */
    private val onWrote: (userId: String, channelId: String) -> Unit = { _, _ -> },
    private val threads: FollowedThreads = FollowedThreads(),
    /** Where the user moderates, timeouts, bans, clears and deletions go through it; see [ModLog]. */
    private val modLog: ModLog? = null,
    /** Puts the marks EventSub sent ahead onto the messages; see [SuspiciousChatters]. */
    private val suspicious: SuspiciousChatters? = null,
    /** Where the user moderates, who was timed out or banned; see [PenalizedChatters]. */
    private val penalized: PenalizedChatters? = null,
    private val moderates: (channel: String) -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Shared ids of recently reported mentions. A Shared Chat message arrives in every channel of
     * the session and would otherwise notify once per open channel.
     */
    private val mentionedShared = LinkedHashSet<String>()
    /**
     * Time of the newest live message per channel, so a reconnect only fetches the gap. In a holder,
     * since a boxed Long per message would be garbage.
     */
    private class Newest(var at: Long)

    private val lastLive = HashMap<String, Newest>()

    fun lastLive(channel: String): Long = lastLive[channel]?.at ?: 0L

    /**
     * How far Twitch's clock is ahead of the phone's, from the newest live messages. Delivery and
     * holding back only ever make a message look older, so a larger reading is taken at once and a
     * smaller one only slowly.
     */
    private var twitchAhead = 0L
    private var twitchAheadKnown = false

    /**
     * The time for a message the user sends now, on Twitch's clock like every other message, so a
     * phone whose clock is off does not put it out of order when history is merged in. Never before
     * the newest message of the channel, which is already on screen above it.
     */
    fun ownTimestamp(channel: String): Long = maxOf(now() + twitchAhead, lastLive(channel))

    private fun measureClock(twitchTime: Long) {
        val reading = twitchTime - now()
        twitchAhead = when {
            !twitchAheadKnown || reading > twitchAhead -> reading
            else -> twitchAhead + (reading - twitchAhead) / CLOCK_SMOOTHING
        }
        twitchAheadKnown = true
    }

    /** A sent message and when it went out, on the phone's clock. */
    private class Pending(val item: ChatItem, val sentAt: Long)

    /**
     * The user's sent messages not yet confirmed by Twitch, oldest first, per channel. Twitch never
     * echoes them; their real id only comes with the USERSTATE answering each accepted PRIVMSG, or
     * a NOTICE for a refused one. Both come in send order, so the oldest is the one being answered.
     */
    private val unconfirmed = HashMap<String, ArrayDeque<Pending>>()

    /** A message the user just sent, shown under a temporary id until Twitch confirms it. */
    fun sent(item: ChatItem) {
        item.reply?.let { threads.wroteIn(it.threadId, by = item.login?.let(accountOf)) }
        buffers.add(item)
        unconfirmed.getOrPut(item.channel) { ArrayDeque() }.addLast(Pending(item, now()))
    }

    /** Whether the sent message [id] still waits for Twitch's answer. */
    fun isUnconfirmed(channel: String, id: String): Boolean = unconfirmed[channel]?.any { it.item.id == id } == true

    /**
     * Gives up on the sent message [id] if Twitch still has not answered: it is struck out, the chat
     * says so, and it goes back into the input like a refused one. Should Twitch have taken it after
     * all, the history after the reconnect brings it back; see [MessageBuffers.dropEchoesOf].
     */
    fun expire(channel: String, id: String) {
        val waiting = unconfirmed[channel] ?: return
        if (!waiting.removeAll { it.item.id == id }) return
        buffers.markDeleted(channel) { it.id == id }
        system(channel, notices.notConfirmed())
        onRefused(channel, id)
    }

    /**
     * The sent message an answer arriving now refers to. Twitch answers within a second; one still
     * waiting after [ECHO_TIMEOUT_MS] lost its answer to a dropped connection.
     */
    private fun answered(channel: String): ChatItem? {
        val waiting = unconfirmed[channel] ?: return null
        val at = now()
        while (waiting.isNotEmpty()) {
            val oldest = waiting.removeFirst()
            if (at - oldest.sentAt <= ECHO_TIMEOUT_MS) return oldest.item
        }
        return null
    }

    fun clear() {
        lastLive.clear()
        twitchAhead = 0L
        twitchAheadKnown = false
        // Answers from the previous connection will not come any more.
        unconfirmed.clear()
        mentionedShared.clear()
    }

    /**
     * For every message as it arrives, also one that has to wait for its channel's emotes before
     * [handle]: by then another account may be connected than the one Twitch is answering.
     */
    fun arrived(msg: IrcMessage) {
        if (msg.command != "USERSTATE" || msg.tag("id") == null) return
        val channelId = msg.channel?.let(rooms::id) ?: return
        rooms.connectedUserId?.let { onWrote(it, channelId) }
    }

    fun handle(msg: IrcMessage) {
        val channel = msg.channel
        when (msg.command) {
            "PRIVMSG", "USERNOTICE" -> if (channel != null) onChatMessage(channel, msg)
            "WHISPER" -> InboxWhisper.from(msg)?.let { onWhisper(it, recipient = msg.params.firstOrNull()) }
            "NOTICE" -> if (channel != null) {
                // Every refusal of a sent message has a msg-id of this form. The message was never
                // delivered, so it is struck out and the notice says why.
                if (msg.tag("msg-id")?.startsWith("msg_") == true) answered(channel)?.let { refused ->
                    buffers.markDeleted(channel) { it.id == refused.id }
                    onRefused(channel, refused.id)
                }
                penaltyOf(msg)?.let { rooms.penalize(channel, it) }
                builder.build(msg, "", null, filters().mentions)?.let(buffers::add)
            }
            "CLEARCHAT" -> if (channel != null) onClearChat(channel, msg)
            "CLEARMSG" -> if (channel != null) {
                msg.tag("target-msg-id")?.let { id ->
                    modLog?.takeIf { moderates(channel) }?.deletedFromIrc(channel, id)
                        ?: buffers.markDeleted(channel) { it.id == id }
                }
            }
            "ROOMSTATE" -> if (channel != null) {
                // The first time a channel reports its id, its emotes can be fetched.
                if (rooms.onRoomState(channel, msg.tags)) rooms.id(channel)?.let(onRoomFound)
            }
            "USERSTATE" -> if (channel != null) {
                rooms.onUserState(channel, msg.tags)
                // Only the USERSTATE answering a PRIVMSG carries an id: the message's.
                msg.tag("id")?.let { id ->
                    answered(channel)?.let { buffers.rename(channel, it.id, id) }
                    // Twitch took a message, so whatever kept the user out is over.
                    rooms.lift(channel)
                }
            }
            "GLOBALUSERSTATE" -> rooms.onGlobalUserState(msg.tags)
        }
    }

    private fun onChatMessage(channel: String, msg: IrcMessage) {
        val current = filters()
        val (mentions, _, rules) = current
        // Read once: the account may change while this runs, and the mention belongs to the one
        // it was matched for.
        val self = selfLogin()
        val built = builder.build(msg, self, rooms.id(channel), mentions) ?: return
        // Muted and hidden messages count as seen too, so a reconnect does not fetch them again.
        lastLive.getOrPut(channel) { Newest(0L) }.at = built.timestamp
        msg.tagLong("tmi-sent-ts")?.let(::measureClock)
        // Before the mute list: muted messages also show whether a session is running.
        if (sharedChats.onLiveMessage(channel, msg.tag("room-id") ?: rooms.id(channel), msg.tag("source-room-id"))) {
            onSharedChatStarted(channel)
        }
        built.sourceRoomId?.let { partner ->
            sharedChats.unknown(listOf(partner)).takeIf { it.isNotEmpty() }?.let(onPartnersFound)
        }
        // A partner's message says nothing about this channel's bans.
        if (built.sourceRoomId == null) built.login?.let { penalized?.lifted(channel, it) }
        if (current.hides(built)) return
        built.rewardId?.let { onReward(it, rooms.id(channel)) }
        val marked = suspicious?.marked(built) ?: built
        val item = rules.apply(marked)?.let { followThread(it, self) } ?: return
        rememberChatter(channel, item)
        buffers.add(item)
        // Live messages only; the history was received long ago.
        if (!item.isOwn) stats.countReceived(channel)
        val watched = windows.isWatching(channel)
        if (!item.isOwn && !watched) buffers.countUnread(channel)
        if (item.isMention) reportMention(item, watched, self)
    }

    /**
     * Merges history into [channel] and returns what was not there yet. What was written from
     * [missedFrom] on counts like a live message: it can mention the user or belong to a followed
     * thread. Null for history that is simply old. [self] is the login the mentions were matched for.
     */
    fun addHistory(channel: String, items: List<ChatItem>, missedFrom: Long?, self: String): List<ChatItem> {
        if (missedFrom == null) return buffers.merge(channel, items)
        val fresh = buffers.merge(channel, items.map { if (it.timestamp >= missedFrom) followThread(it, self) else it })
        val watched = windows.isWatching(channel)
        fresh.forEach { if (it.isMention && !it.deleted && it.timestamp >= missedFrom) reportMention(it, watched, self) }
        return fresh
    }

    private fun reportMention(item: ChatItem, watched: Boolean, self: String) {
        if (!firstSighting(item)) return
        stats.countMention(item.login?.let { TalkedTo(it.lowercase(), item.displayName ?: it) })
        onMention(item, watched, accountOf(self))
    }

    /**
     * Follows a thread the user takes part in, and makes a reply in a followed thread a mention.
     * Twitch only marks the user in a reply that answers them directly. [self] is the login [item]
     * was built for: after an account switch, that one's threads are gone and it follows no more.
     */
    private fun followThread(item: ChatItem, self: String): ChatItem {
        val reply = item.reply ?: return item
        val account = accountOf(self)
        if (item.isOwn || reply.parentLogin.equals(self, ignoreCase = true)) {
            threads.wroteIn(reply.threadId, account)
            return item
        }
        return if (threads.replied(reply.threadId, account) && !item.isMention) item.copy(isMention = true) else item
    }

    /** False for a Shared Chat message already reported through another channel of the session. */
    private fun firstSighting(item: ChatItem): Boolean {
        val shared = item.sharedId ?: return true
        if (!mentionedShared.add(shared)) return false
        if (mentionedShared.size > MENTIONS_REMEMBERED) mentionedShared.remove(mentionedShared.first())
        return true
    }

    /**
     * Binds the whisper to the account Twitch addressed it to. Fixed here, because by the time it is
     * stored or notified another account may be active; one for an account that is gone is dropped.
     */
    private fun onWhisper(whisper: InboxWhisper, recipient: String?) {
        val owner = recipient?.let(accountOf) ?: return
        val muted = filters().muted
        if (muted.mutes(whisper.login, whisper.displayName, whisper.text)) return
        onWhisper(whisper.copy(owner = owner), windows.isWatchingWhispers())
    }

    private fun onClearChat(channel: String, msg: IrcMessage) {
        val target = msg.trailing
        val log = modLog?.takeIf { moderates(channel) }
        if (target == null) {
            log?.fromIrc(channel, null, null, notices.chatCleared()) ?: system(channel, notices.chatCleared())
            return
        }
        buffers.markDeleted(channel) { it.login == target }
        val duration = msg.tag("ban-duration")
        if (target.equals(selfLogin(), ignoreCase = true)) {
            val seconds = duration?.toLongOrNull()
            rooms.penalize(channel, if (seconds == null) Penalty.Banned else Penalty.TimedOut(now() + seconds * 1000))
        }
        if (penalized != null && moderates(channel)) {
            if (duration != null) penalized.timedOut(channel, target, duration.toLongOrNull() ?: 0) else penalized.banned(channel, target)
        }
        val seconds = duration?.toIntOrNull()
        val text = if (duration != null) notices.timeout(target, seconds ?: 0) else notices.ban(target)
        log?.fromIrc(channel, target, seconds, text) ?: system(channel, text)
    }

    /**
     * What a refusal says about the user's own timeout or ban. After a restart this is how one is
     * learned: the CLEARCHAT came while the app was closed.
     */
    private fun penaltyOf(msg: IrcMessage): Penalty? = when (msg.tag("msg-id")) {
        // "You are timed out for 297 more seconds."
        "msg_timedout" -> msg.trailing?.let { SECONDS.find(it) }?.value?.toLongOrNull()?.let { Penalty.TimedOut(now() + it * 1000) }
        "msg_banned" -> Penalty.Banned
        else -> null
    }

    /** Everyone who writes can be completed and colored after an "@". */
    fun rememberChatter(channel: String, item: ChatItem) {
        val login = item.login ?: return
        chatters.remember(channel, login, item.displayName, item.color)
    }

    private fun system(channel: String, text: String) = buffers.add(
        ChatItem(
            id = UUID.randomUUID().toString(), channel = channel, kind = MessageKind.Notice,
            timestamp = System.currentTimeMillis(), systemText = text, text = text,
        )
    )

    private companion object {
        /** How long a sent message waits for Twitch's confirmation. */
        const val ECHO_TIMEOUT_MS = 10_000L

        /** A smaller clock reading moves the estimate this many times less than its difference. */
        const val CLOCK_SMOOTHING = 64

        /** Live copies arrive within moments, but a reconnect can bring this many of one channel first. */
        const val MENTIONS_REMEMBERED = 800

        val SECONDS = Regex("\\d+")
    }
}
