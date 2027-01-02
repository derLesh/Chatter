package me.lesh.chatter.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote

/** The settings as applied to arriving messages; replaced as a whole when they change. */
data class ChatFilters(
    val mentions: MentionMatcher = MentionMatcher("", emptyList()),
    val muted: MuteFilter = MuteFilter(),
    val rules: RuleEngine = RuleEngine(),
    val watchStreaks: Boolean = true,
    /** Whether the active account's whispers also show in every open chat. */
    val whispersInChat: Boolean = true,
    /** Whether a gift of many subs is one line; see [CommunityGifts]. */
    val giftsInOneLine: Boolean = false,
) {
    /** Whether [item] is left out of the chat, before rules see it. */
    fun hides(item: ChatItem): Boolean = muted.mutes(item) || (item.watchStreak != null && !watchStreaks)
}

/** The login, owner and filters read together for one message or history operation. */
data class ChatSnapshot(
    val login: String = "",
    val owner: String? = null,
    val filters: ChatFilters = ChatFilters(),
) {
    /** Stable across a token refresh; the login also separates guests and removed accounts. */
    val account: String get() = owner ?: login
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
    private val state: () -> ChatSnapshot,
    /** The user id of the account on the phone with this login; null for one that is gone. */
    private val accountOf: (login: String) -> String?,
    /**
     * A mention, whether its channel was on screen, and the user id of the account it was matched
     * for (null when that account is gone).
     */
    private val onMention: (item: ChatItem, watched: Boolean, owner: String?) -> Unit,
    /**
     * A Shared Chat copy of a mention given to [onMention] already. [countedIn] is the channel that
     * counts the mention as unread, set when this copy is the first one seen arriving.
     */
    private val onMentionCopy: (item: ChatItem, watched: Boolean, owner: String?, countedIn: String?) -> Unit = { _, _, _, _ -> },
    /** Notifies about a mention not on screen; false where its channel or a rule keeps it quiet. */
    private val alert: (item: ChatItem, owner: String?) -> Boolean = { _, _ -> true },
    /** A whisper with its [InboxWhisper.owner] set, and whether its conversation was open. */
    private val onWhisper: (whisper: InboxWhisper, watched: Boolean) -> Unit,
    /** A whisper given already, again with the emotes it lacked; see [WhisperInboxRepository.add]. */
    private val onWhisperEmotes: (whisper: InboxWhisper) -> Unit = {},
    /**
     * A channel reported its Twitch id for the first time; its emotes and badges can be fetched.
     */
    private val onRoomFound: (channelId: String) -> Unit,
    private val sharedChats: SharedChats = SharedChats(),
    private val onSharedChatStarted: (channel: String) -> Unit = {},
    /** Shared Chat partners whose messages arrived before they were known. */
    private val onPartnersFound: (ids: List<String>) -> Unit = {},
    /** Twitch refused the message the user sent in [channel] under the temporary id [echoId]. */
    private val onRefused: (channel: String, echoId: String) -> Unit = { _, _ -> },
    /** A message entered for a channel point reward arrived; see [RewardNames.seen]. */
    private val onReward: (rewardId: String, channelId: String?) -> Unit = { _, _ -> },
    /** Twitch took a message of the user's, with the Twitch ids of the account it went out as and of the channel. */
    private val onWrote: (userId: String, channelId: String) -> Unit = { _, _ -> },
    /** The account [owner] just wrote in [channel] on another device, [at] Twitch's time. */
    private val onWroteElsewhere: (channel: String, owner: String?, at: Long) -> Unit = { _, _, _ -> },
    private val wasReadElsewhere: (missed: ChatItem) -> Boolean = { false },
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
    private val whisperCopies = WhisperCopies(now)
    private val gifts = CommunityGifts()

    private class ReportedMention(
        /** The channel that counts it as unread; null once a copy was seen. */
        var countedIn: String?,
        /** Whether the user was alerted or a copy was on screen. */
        var noticed: Boolean = false,
    )

    /**
     * Recently reported mentions by shared id. A Shared Chat message arrives in every channel of the
     * session and would otherwise notify once per open channel, but a quiet channel's copy must not
     * silence the others.
     */
    private val mentionedShared = LinkedHashMap<String, ReportedMention>()

    /** The [ChatSnapshot.account] that [mentionedShared] belongs to. */
    private var mentionedAccount: String? = null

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

    /** [phoneTime] on Twitch's clock; null until a live message told how far the two are apart. */
    fun onTwitchClock(phoneTime: Long): Long? = if (twitchAheadKnown) phoneTime + twitchAhead else null

    private fun measureClock(twitchTime: Long) {
        val reading = twitchTime - now()
        twitchAhead = when {
            !twitchAheadKnown || reading > twitchAhead -> reading
            else -> twitchAhead + (reading - twitchAhead) / CLOCK_SMOOTHING
        }
        twitchAheadKnown = true
    }

    /** A sent message and when it went out, on the phone's clock. */
    private class Pending(val item: ChatItem, val sentAt: Long) {
        /** The connection it went out on is gone, and with it Twitch's answer; [expire] gives up on it. */
        var answerLost = false
        val answer = CompletableDeferred<TwitchAnswer>()
    }

    /**
     * The user's sent messages not yet confirmed by Twitch, oldest first, per channel. Twitch never
     * echoes them; their real id only comes with the USERSTATE answering each accepted PRIVMSG, or
     * a NOTICE for a refused one. Both come in send order, so the oldest is the one being answered.
     */
    private val unconfirmed = HashMap<String, ArrayDeque<Pending>>()

    /**
     * The user's sent messages the stats do not have yet, oldest first. A refused or given up one
     * stays in here, because it can still turn up in the chat; see [countIfTurnedUp].
     */
    private val uncounted = ArrayDeque<Pending>()

    private fun countSent(pending: Pending) {
        if (!uncounted.remove(pending)) return
        val item = pending.item
        val emotes = item.segments.filterIsInstance<Segment.EmoteSeg>()
            .flatMap { listOf(it.emote) + it.overlays }
            .distinctBy { it.name }
            .map { UsedEmote(it.name, it.url) }
        stats.countSent(item.channel, emotes, Addressees.of(item, item.login.orEmpty()), pending.sentAt)
        // Once sent again, a refused message would be found in this one when the history is loaded.
        uncounted.removeAll { !isUnconfirmed(it.item.channel, it.item.id) && isSameMessage(it.item, item) }
    }

    private fun isSameMessage(a: ChatItem, b: ChatItem): Boolean =
        a.channel == b.channel && a.login.equals(b.login, ignoreCase = true) && buffers.sameWords(a.text, b.text)

    /**
     * Counts a sent message Twitch took after all: a mod let through what AutoMod held, or only the
     * answer was lost. Found by its author, as after an account switch it is no longer the user's own.
     */
    private fun countIfTurnedUp(message: ChatItem) {
        if (uncounted.isEmpty()) return
        uncounted.firstOrNull { message.timestamp >= it.item.timestamp - ECHO_TIMEOUT_MS && isSameMessage(it.item, message) }
            ?.let(::countSent)
    }

    /** The messages Twitch refused, by temporary id: true for one AutoMod holds, which a mod can still let through. */
    private val refusedHere = LinkedHashMap<String, Boolean>()

    /** A message the user just sent, shown under a temporary id until Twitch confirms it. The answer always completes. */
    fun sent(item: ChatItem): Deferred<TwitchAnswer> {
        item.reply?.let { threads.wroteIn(it.threadId, by = item.login?.let(accountOf)) }
        buffers.add(item)
        val pending = Pending(item, now())
        unconfirmed.getOrPut(item.channel) { ArrayDeque() }.addLast(pending)
        uncounted.addLast(pending)
        if (uncounted.size > UNCOUNTED_KEPT) uncounted.removeFirst()
        return pending.answer
    }

    /** Or the next message's answer, on the new connection, would be taken for theirs. */
    fun connectionLost() = unconfirmed.values.forEach { waiting -> waiting.forEach { it.answerLost = true } }

    /** Whether the sent message [id] still waits for Twitch's answer. */
    fun isUnconfirmed(channel: String, id: String): Boolean = unconfirmed[channel]?.any { it.item.id == id } == true

    /**
     * Twitch sent [items] of [channel] back, not added yet. A message the user sent that is among them
     * was taken, though its answer may be lost: it gives way to Twitch's copy and is waited for no longer.
     */
    fun sentBack(channel: String, items: List<ChatItem>) {
        val taken = buffers.dropEchoesOf(channel, items)
        val waiting = unconfirmed[channel] ?: return
        waiting.filter { it.item.id in taken }.forEach {
            it.answer.complete(TwitchAnswer.Taken)
            // An answer still on its way has to find it, or it would be taken for the next message's.
            if (it.answerLost) waiting.remove(it)
        }
    }

    /**
     * Gives up on the sent message [id] if Twitch still has not answered: it is struck out, the chat
     * says so, and it goes back into the input like a refused one. Nothing happens if Twitch sent it
     * back meanwhile; see [sentBack].
     */
    fun expire(channel: String, id: String) {
        val waiting = unconfirmed[channel] ?: return
        val pending = waiting.firstOrNull { it.item.id == id } ?: return
        waiting.remove(pending)
        if (!pending.answer.complete(TwitchAnswer.None)) return
        // The user left the channel or switched accounts, which is why no answer came.
        if (channel !in buffers.channels() || !pending.item.login.equals(state().login, ignoreCase = true)) countSent(pending)
        buffers.markDeleted(channel) { it.id == id }
        system(channel, notices.notConfirmed())
        onRefused(channel, id)
    }

    /**
     * The sent message an answer arriving now refers to. Twitch answers within a second; one still
     * waiting after [ECHO_TIMEOUT_MS] lost its answer to a dropped connection.
     */
    private fun answered(channel: String, answer: TwitchAnswer): ChatItem? {
        val waiting = unconfirmed[channel] ?: return null
        val at = now()
        while (true) {
            val oldest = waiting.firstOrNull { !it.answerLost } ?: return null
            waiting.remove(oldest)
            val inTime = at - oldest.sentAt <= ECHO_TIMEOUT_MS
            oldest.answer.complete(if (inTime) answer else TwitchAnswer.None)
            // One that is too late for its answer still stays in the chat as sent.
            if (!inTime || answer == TwitchAnswer.Taken) countSent(oldest)
            if (inTime) return oldest.item
        }
    }

    fun clear() {
        lastLive.clear()
        twitchAhead = 0L
        twitchAheadKnown = false
        // Answers from the previous connection will not come any more.
        unconfirmed.values.flatten().forEach {
            it.answer.complete(TwitchAnswer.None)
            countSent(it)
        }
        unconfirmed.clear()
        uncounted.clear()
        refusedHere.clear()
        mentionedShared.clear()
        gifts.clear()
    }

    fun forgetGifts(channel: String) = gifts.forget(channel)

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
            "WHISPER" -> InboxWhisper.from(msg)?.let { whisperFromIrc(it, recipient = msg.params.firstOrNull()) }
            "NOTICE" -> if (channel != null) {
                // Every refusal of a sent message has a msg-id of this form. The message was never
                // delivered, so it is struck out and the notice says why.
                if (msg.tag("msg-id")?.startsWith("msg_") == true) answered(channel, TwitchAnswer.Refused)?.let { refused ->
                    refusedHere[refused.id] = msg.tag("msg-id").orEmpty().startsWith(HELD)
                    if (refusedHere.size > REFUSED_REMEMBERED) refusedHere.remove(refusedHere.keys.first())
                    buffers.markDeleted(channel) { it.id == refused.id }
                    onRefused(channel, refused.id)
                }
                penaltyOf(msg)?.let { rooms.penalize(channel, it) }
                builder.build(msg, "", null, state().filters.mentions)?.let(buffers::add)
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
                    answered(channel, TwitchAnswer.Taken)?.let { buffers.rename(channel, it.id, id) }
                    // Twitch took a message, so whatever kept the user out is over.
                    rooms.lift(channel)
                }
            }
            "GLOBALUSERSTATE" -> rooms.onGlobalUserState(msg.tags)
        }
    }

    private fun onChatMessage(channel: String, msg: IrcMessage) {
        val current = state()
        val (mentions, _, rules) = current.filters
        val built = builder.build(msg, current.login, rooms.id(channel), mentions) ?: return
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
        countIfTurnedUp(built)
        // Before the mute list and the rules, which can hide the user's own messages too.
        if (isFromAnotherDevice(built)) onWroteElsewhere(channel, accountOf(current.login), built.timestamp)
        // On its way while the connection changed, a message of the user's comes back live.
        if (unconfirmed[channel]?.any { it.answerLost } == true) sentBack(channel, listOf(built))
        // A partner's message says nothing about this channel's bans.
        if (built.sourceRoomId == null) built.login?.let { penalized?.lifted(channel, it) }
        if (leavesOut(built, current)) return
        built.rewardId?.let { onReward(it, rooms.id(channel)) }
        val marked = suspicious?.marked(built) ?: built
        val item = rules.apply(marked)?.let { followThread(it, current) } ?: return
        rememberChatter(channel, item)
        buffers.add(item)
        // Live messages only; the history was received long ago.
        if (!item.isOwn) stats.countReceived(channel)
        val watched = windows.isWatching(channel)
        if (!item.isOwn && !watched) buffers.countUnread(channel)
        if (item.isMention) reportMention(item, watched, current)
    }

    /**
     * Whether [item], live or from the history, does not reach the chat at all. Asked for each message
     * in the order they were written.
     */
    fun leavesOut(item: ChatItem, current: ChatSnapshot): Boolean =
        current.filters.hides(item) || (gifts.isCovered(item, current.login) && current.filters.giftsInOneLine)

    /**
     * Twitch sends a message to all connections of its author but the one it was written on, and
     * Chatter has only one. That is no rule for notices such as an announcement: Chatter sends those
     * through Twitch's API, and they come back.
     */
    private fun isFromAnotherDevice(live: ChatItem): Boolean =
        live.isOwn && live.kind != MessageKind.UserNotice && live.sourceRoomId == null && !buffers.wasSentHere(live, refusedHere)

    /**
     * Merges history into [channel] and returns what was not there yet. What was written from
     * [missedFrom] on counts like a live message: it is unread, can mention the user or belong to a
     * followed thread. Null for history that is simply old. [current] is the snapshot the items were built with.
     */
    fun addHistory(channel: String, items: List<ChatItem>, missedFrom: Long?, current: ChatSnapshot): List<ChatItem> {
        // The last names of a gift can arrive live before the history brings its first line.
        if (current.filters.giftsInOneLine && items.any { it.communityGift != null }) {
            buffers.removeAll(channel) { gifts.isCovered(it, current.login) }
        }
        if (missedFrom == null) return buffers.merge(channel, items).onEach(::countIfTurnedUp)
        val fresh = buffers.merge(channel, items.map { if (it.timestamp >= missedFrom) followThread(it, current) else it })
        val watched = windows.isWatching(channel)
        for (item in fresh) {
            countIfTurnedUp(item)
            if (item.deleted || item.timestamp < missedFrom) continue
            if (!item.isOwn && !watched && !wasReadElsewhere(item)) buffers.countUnread(channel)
            if (item.isMention) reportMention(item, watched, current)
        }
        return fresh
    }

    private fun reportMention(item: ChatItem, watched: Boolean, current: ChatSnapshot) {
        if (current.account != mentionedAccount) {
            mentionedShared.clear()
            mentionedAccount = current.account
        }
        val reported = item.sharedId?.let(mentionedShared::get)
        // Null once the account was removed while this ran: its inbox is gone.
        val owner = accountOf(current.login)
        if (reported == null) {
            stats.countMention(item.login?.let { TalkedTo(it.lowercase(), item.displayName ?: it) })
            onMention(item, watched, owner)
        } else {
            val seen = watched && !item.historical
            onMentionCopy(item, watched, owner, reported.countedIn.takeIf { seen })
            if (seen) reported.countedIn = null
        }
        if (reported?.noticed == true) return
        val mention = reported ?: ReportedMention(countedIn = item.channel.takeIf { !watched })
        mention.noticed = watched || alert(item, owner)
        item.sharedId?.let { mentionedShared[it] = mention }
        if (mentionedShared.size > MENTIONS_REMEMBERED) mentionedShared.remove(mentionedShared.keys.first())
    }

    /**
     * Follows a thread the user takes part in, and makes a reply in a followed thread a mention.
     * Twitch only marks the user in a reply that answers them directly. [current] is the snapshot
     * [item] was built for: after an account switch, that one's threads are gone and it follows no more.
     */
    private fun followThread(item: ChatItem, current: ChatSnapshot): ChatItem {
        val reply = item.reply ?: return item
        if (item.isOwn || reply.parentLogin.equals(current.login, ignoreCase = true)) {
            // An answer the user unmentioned leaves the thread unfollowed, so its next replies stay quiet.
            if (item.isOwn || item.silenced != Silenced.Mention) threads.wroteIn(reply.threadId, current.owner)
            return item
        }
        val followed = !item.isMention && item.silenced != Silenced.Mention && threads.replied(reply.threadId, current.owner)
        return if (followed) item.copy(isMention = true) else item
    }

    /**
     * Binds the whisper to the account Twitch addressed it to. Fixed here, because by the time it is
     * stored or notified another account may be active; one for an account that is gone is dropped.
     */
    private fun whisperFromIrc(whisper: InboxWhisper, recipient: String?) {
        val owner = recipient?.let(accountOf) ?: return
        val self = state().login
        receiveWhisper(WhisperCopies.Route.Irc, whisper, owner, self, toActiveAccount = recipient.equals(self, ignoreCase = true))
    }

    /** A whisper EventSub delivered to [owner]'s session. One the user sent is recorded when sending. */
    fun whisperFromEventSub(owner: String, event: EventSubEvent.Whispered) {
        if (event.toUserId != owner) return
        val whisper = InboxWhisper.from(event, color = chatters.colorOf(event.fromLogin))
        val self = state().login
        receiveWhisper(WhisperCopies.Route.EventSub, whisper, owner, self, toActiveAccount = self.isNotEmpty() && accountOf(self) == owner)
    }

    private fun receiveWhisper(route: WhisperCopies.Route, whisper: InboxWhisper, owner: String, self: String, toActiveAccount: Boolean) {
        val current = state()
        val earlier = whisperCopies.earlierCopy(route, owner, whisper.login, whisper.text, whisper.id)
        if (earlier != null) {
            // EventSub sends no emotes, so IRC's copy coming second still brings them.
            if (whisper.emotes != null) addWhisperEmotes(whisper.copy(id = earlier, owner = owner), self, toActiveAccount)
            return
        }
        if (current.filters.muted.mutes(whisper.login, whisper.displayName, whisper.text)) return
        if (toActiveAccount) showInChats(whisper, self, current.filters)
        onWhisper(whisper.copy(owner = owner), windows.isReading(whisper))
    }

    /** Draws the copy kept of [whisper] again with its emotes, and has the inbox keep them. */
    private fun addWhisperEmotes(whisper: InboxWhisper, self: String, toActiveAccount: Boolean) {
        if (toActiveAccount && state().filters.whispersInChat) {
            val id = WHISPER_ID_PREFIX + whisper.id
            for (channel in buffers.channels()) {
                buffers.update(channel, id) { shown -> whisperLine(channel, whisper, self, id, shown.timestamp, shown.historical) }
            }
        }
        onWhisperEmotes(whisper)
    }

    /**
     * A whisper [owner] just sent, for the chats if [owner] is still the active account; see
     * [showInChats]. Checked here on the worker, where an account switch cannot come in between.
     */
    fun sentWhisper(owner: String, whisper: InboxWhisper) {
        val current = state()
        val self = current.login
        if (self.isEmpty() || accountOf(self) != owner) return
        showInChats(whisper.copy(outgoing = true), self, current.filters)
    }

    /**
     * Puts a whisper of the active account into every open channel, as each channel shows the
     * user's name. All copies share one id, so a combined chat shows it once. Not counted as
     * unread: a whisper is no news of the channel, and the inbox has it.
     */
    private fun showInChats(whisper: InboxWhisper, self: String, filters: ChatFilters) {
        if (!filters.whispersInChat) return
        // The inbox's id, so putting it back after a restart finds it there.
        val id = WHISPER_ID_PREFIX + whisper.id
        for (channel in buffers.channels()) {
            buffers.add(whisperLine(channel, whisper, self, id, ownTimestamp(channel), historical = false))
        }
    }

    /**
     * Puts the active account's whispers from the inbox, [stored], back into [channel] after its
     * history loaded, as far back as that history goes. The chat is only kept in memory, so after
     * a restart they would be gone while the channel's messages around them come back.
     */
    fun restoreWhispers(channel: String, stored: List<InboxWhisper>, current: ChatSnapshot = state()) {
        if (!current.filters.whispersInChat) return
        val self = current.login.ifEmpty { return }
        val oldest = buffers.oldestWritten(channel) ?: return
        // Those shown already have the inbox's id, so merging leaves them out.
        val muted = current.filters.muted
        // Right after a switch the inbox can still hold the previous account's.
        val lines = stored.filter { it.owner == current.owner && it.timestamp >= oldest }
            .filterNot { !it.outgoing && muted.mutes(it.login, it.displayName, it.text) }
            .map { whisperLine(channel, it, self, WHISPER_ID_PREFIX + it.id, it.timestamp, historical = true) }
        if (lines.isNotEmpty()) buffers.merge(channel, lines)
    }

    private fun whisperLine(channel: String, whisper: InboxWhisper, self: String, id: String, timestamp: Long, historical: Boolean): ChatItem {
        val state = rooms.userState(channel)
        val ownName = state["display-name"]?.ifEmpty { null } ?: self
        val ownColor = MessageBuilder.parseColor(state["color"])
        val partner = chatters.find(channel, whisper.login)
        val partnerColor = whisper.color ?: partner?.color
        // A sent whisper only has the display name when its recipient had to be looked up.
        val partnerName = if (whisper.displayName == whisper.login) partner?.displayName ?: whisper.login else whisper.displayName
        val line = WhisperLine(
            toLogin = if (whisper.outgoing) whisper.login else self,
            toDisplayName = if (whisper.outgoing) partnerName else ownName,
            toColor = if (whisper.outgoing) partnerColor else ownColor,
            outgoing = whisper.outgoing,
            partnerUserId = whisper.userId,
        )
        return builder.buildWhisper(
            channel = channel,
            channelId = rooms.id(channel),
            id = id,
            login = if (whisper.outgoing) self else whisper.login,
            displayName = if (whisper.outgoing) ownName else partnerName,
            userId = if (whisper.outgoing) accountOf(self) else whisper.userId,
            color = if (whisper.outgoing) ownColor else partnerColor,
            text = whisper.text,
            emotesTag = whisper.emotes,
            timestamp = timestamp,
            whisper = line,
            historical = historical,
        )
    }

    private fun onClearChat(channel: String, msg: IrcMessage) {
        val target = msg.trailing
        val log = modLog?.takeIf { moderates(channel) }
        if (target == null) {
            log?.fromIrc(channel, null, null, notices.chatCleared()) ?: system(channel, notices.chatCleared())
            return
        }
        // A whisper was not written in the channel, so a timeout there does not take it away.
        buffers.markDeleted(channel) { it.login == target && it.whisper == null }
        val duration = msg.tag("ban-duration")
        if (target.equals(state().login, ignoreCase = true)) {
            val seconds = duration?.toLongOrNull()
            rooms.penalize(channel, if (seconds == null) Penalty.Banned else Penalty.TimedOut.startingAt(now(), seconds))
        }
        if (penalized != null && moderates(channel)) {
            val length = duration?.let { it.toLongOrNull() ?: 0 }
            if (length != null) penalized.timedOut(channel, target, length) else penalized.banned(channel, target)
            // IRC names no mod, so it may be the user's.
            penalized.given.reported(channel, target, length, PenaltySource.Irc, byUser = true)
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
        "msg_timedout" -> msg.trailing?.let { SECONDS.find(it) }?.value?.toLongOrNull()?.let { Penalty.TimedOut.startingAt(now(), it) }
        "msg_banned" -> Penalty.Banned
        else -> null
    }

    /** Everyone who writes can be completed and colored after an "@". */
    fun rememberChatter(channel: String, item: ChatItem) {
        val login = item.login ?: return
        chatters.remember(channel, login, item.displayName, item.color)
    }

    private fun system(channel: String, text: String) = buffers.add(ChatItem.notice(channel, text))

    private companion object {
        /** How long a sent message waits for Twitch's confirmation. */
        const val ECHO_TIMEOUT_MS = 10_000L

        /** A mod's 30 seconds of messages at Twitch's limit; the rest is refused ones, kept while there is room. */
        const val UNCOUNTED_KEPT = 100

        /** A smaller clock reading moves the estimate this many times less than its difference. */
        const val CLOCK_SMOOTHING = 64

        /** Live copies arrive within moments, but a reconnect can bring this many of one channel first. */
        const val MENTIONS_REMEMBERED = 800

        /** Also begins the refusal for blocked terms. Taking that for held leaves mentions unread at worst, the reverse could clear them. */
        const val HELD = "msg_rejected"

        const val REFUSED_REMEMBERED = 100

        val SECONDS = Regex("\\d+")

        const val WHISPER_ID_PREFIX = "whisper-"
    }
}
