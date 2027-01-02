package me.lesh.chatter.chat

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockList
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.emotes.label
import me.lesh.chatter.eventsub.EventSubDelivery
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.RecentMessages
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.net.isTransientFailure
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.util.runCatchingCancellable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** What the mention and mute filters are built from. */
private data class FilterWords(
    val login: String,
    val shownName: String,
    val owner: String?,
    val mention: List<String>,
    val mute: List<String>,
    val blocked: BlockList,
)

/** Twitch refused the message sent in [channel] as [ChatRepository.send]'s `sendId`. */
data class Refusal(val channel: String, val sendId: String)

/** What the mention inbox has to follow, in the order it happened. */
sealed interface InboxChange

/**
 * A mention that just arrived, whether the user saw it arrive, and the user id of the account it was
 * addressed to. Null [owner]: that account is gone, and nobody's inbox takes the mention.
 */
data class MentionEvent(
    val item: ChatItem,
    val seen: Boolean,
    val owner: String?,
    /** Counts up with every mention; see [ChatRepository.isAnsweredElsewhere]. */
    val number: Long,
) : InboxChange

/** The Shared Chat message of an earlier [MentionEvent] came to another channel too; [seen] and [owner] as there. */
data class MentionCopy(val item: ChatItem, val seen: Boolean, val owner: String?) : InboxChange

/** The account [owner] wrote in [channel] on another device, so its mentions there up to now are read. */
data class AnsweredElsewhere(val channel: String, val owner: String) : InboxChange

/** What Twitch says to a message that went out. */
enum class TwitchAnswer {
    Taken,
    Refused,

    /** No answer in time: Twitch may have the message or not. */
    None,
}

sealed interface SendResult {
    /** A message went out, which is no promise that it arrives; see [TwitchAnswer]. A command worked. */
    data object Ok : SendResult
    data object Empty : SendResult
    data object NotConnected : SendResult
    data object RateLimited : SendResult
    /** A command did not work (unknown, wrong usage or refused); the chat says why. */
    data object CommandError : SendResult
    /** A command was not run, as it names the people with these [logins] by the user's nickname for them. */
    data class NicknameInCommand(val logins: List<String>) : SendResult
}

/**
 * Owns the chat of all channels. Every mutation runs on the single-threaded [worker], so no locks
 * are needed. Messages live in [MessageBuffers], and [IncomingMessages] handles what Twitch sends.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepository(
    private val context: Context,
    private val irc: ChatConnection,
    private val builder: MessageBuilder,
    private val emotes: EmoteRepository,
    private val badges: BadgeRepository,
    private val cheermotes: CheermoteRepository,
    private val channelRepo: ChannelRepository,
    private val thirdParty: ThirdPartyApi,
    private val helix: HelixApi,
    private val auth: AuthRepository,
    private val commands: CommandExecutor,
    private val notices: ChatNotices,
    private val modNotices: ModLogNotices,
    private val holdNotices: OwnHoldNotices,
    private val chatterRegistry: ChatterRegistry,
    private val blocked: BlockedUsersRepository,
    private val stats: ChatStats,
    private val rules: StateFlow<List<ChatRule>>,
    private val settings: StateFlow<Settings>,
    /** What EventSub reports; see [me.lesh.chatter.eventsub.EventSubClient]. */
    private val events: Flow<EventSubDelivery>,
    private val scope: CoroutineScope,
    /** See [IncomingMessages]. */
    onWrote: (userId: String, channelId: String) -> Unit,
    /**
     * The mentions of [channel] were answered on another device, so their notification can go. Called
     * on the worker, before any later mention is given out.
     */
    private val onAnsweredElsewhere: (channel: String) -> Unit = {},
    /** The active account's whispers as the inbox keeps them, to put back into a reloaded chat. */
    private val storedWhispers: () -> List<InboxWhisper> = { emptyList() },
    /** Returns once [settings] holds what is stored: by default the history is on. */
    private val awaitSettings: suspend () -> Unit = {},
    /** The user's nicknames for others, by lowercase login. */
    nicknames: suspend () -> Map<String, String> = { emptyMap() },
    /** The phone's time of day. */
    private val now: () -> Long = System::currentTimeMillis,
    /** Injected for tests. */
    private val worker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    /** Injected for tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    val rooms = Rooms()

    private val buffers = MessageBuffers(scope, worker, settings, rooms.moderated)

    val windows = ChatWindows()

    val sharedChats = SharedChats()

    val pins = PinnedMessages(helix, auth, rooms, buffers, builder, worker, now = ::twitchTime)

    val rewards = RewardNames(helix, auth, scope)

    val threads = FollowedThreads(account = { auth.account?.userId })

    private val autoMod = AutoModHolds(buffers, builder, rooms, now = ::twitchTime)

    private val modLog = ModLog(buffers, modNotices)

    private val ownHolds = OwnHolds(buffers, holdNotices, now = ::twitchTime)

    val suspicious = SuspiciousChatters(buffers, builder, addWithheld = ::addWithheld)

    val penalized = PenalizedChatters()

    val modActivity = ModActivity()

    val unbanRequests = UnbanRequests(helix, auth, rooms)

    /** Raids to go along with; see [Raids]. */
    val raids = Raids()

    private val channelChanges = ChannelChanges { ch -> channelRepo.info.value[ch].let { it?.title.orEmpty() to it?.game.orEmpty() } }

    // State touched only on `worker`

    /**
     * The first load of each open channel, running or done. Cancelled when the channel goes, so a
     * load it gets on coming back is not disturbed by what the old one still waits for.
     */
    private val firstLoads = HashMap<String, Job>()

    /**
     * What each channel still asks the history service for besides its first load. Cancelled when the
     * connection drops: the reconnect asks for all of it.
     */
    private val catchUps = HashMap<String, Job>()

    /** Channels whose first load has yet to ask, so a reconnect needs no request of its own for them. */
    private val historyNotAsked = ConcurrentHashMap.newKeySet<String>()

    /**
     * Channels that wait for their JOIN, or for an answer, to catch up. One still in here at the next
     * connection asks at once: with a connection that keeps dropping, late JOINs would never come.
     */
    private val notCaughtUp = HashSet<String>()

    /** Since when each channel is open, on the phone's clock: a mention written from then on is news. */
    private val openedAt = HashMap<String, Long>()

    /** Whether the chat was connected since the start or the last [reset]; the next connection is then a reconnect. */
    private var wasConnected = false
    private var joinedChannels: List<String> = emptyList()
    /** Takes [ChatStatus.LoadingMissed] back once the channels on screen have their answers. */
    private var missedPill: Job? = null
    private var unbanReload: Job? = null

    /**
     * Messages of channels just joined whose emotes are not there yet. Shown at once, their words
     * would turn into emotes a moment later and the taller lines would make the chat jump.
     */
    private val held = HashMap<String, ArrayList<IrcMessage>>()

    /**
     * The emote and badge load of each channel id, started by whichever comes first: the channel's
     * own load or its first ROOMSTATE.
     */
    private val listLoads = ConcurrentHashMap<String, ListLoad>()

    /** The account and settings as applied to arriving messages; replaced as a whole when they change. */
    @Volatile private var state = auth.account.let { account ->
        ChatSnapshot(login = account?.login.orEmpty(), owner = account?.userId)
    }

    /** What the filters in [state] are made of. Worker only. */
    private var filterWords: FilterWords? = null

    /** The account [awaitBlockList] gave up on, so only one wait is lost if nobody loads its list. Worker only. */
    private val noBlockListFor = MutableStateFlow<String?>(null)

    private val incoming = IncomingMessages(
        builder = builder,
        buffers = buffers,
        rooms = rooms,
        windows = windows,
        chatters = chatterRegistry,
        notices = notices,
        stats = stats,
        state = { state },
        accountOf = { login -> auth.accounts.value.firstOrNull { it.login.equals(login, ignoreCase = true) }?.userId },
        onMention = ::onMention,
        onMentionCopy = ::onMentionCopy,
        alert = ::alert,
        onWhisper = ::onWhisper,
        onWhisperEmotes = { _whispers.trySend(WhisperForInbox(it, emotesOnly = true)) },
        onRoomFound = { channelId -> loadEmotesAndBadges(channelId) },
        sharedChats = sharedChats,
        onSharedChatStarted = { channel -> scope.launch { loadSharedChat(channel) } },
        onPartnersFound = { ids -> scope.launch { describePartners(ids) } },
        onRefused = { channel, echoId -> _refused.tryEmit(Refusal(channel, echoId.removePrefix(MessageBuilder.OWN_ID_PREFIX))) },
        onReward = rewards::seen,
        onWrote = onWrote,
        onWroteElsewhere = ::onWroteElsewhere,
        wasReadElsewhere = ::wasReadElsewhere,
        threads = threads,
        modLog = modLog,
        suspicious = suspicious,
        penalized = penalized,
        moderates = { it in rooms.moderated.value },
        now = now,
    )

    /** Now on Twitch's clock, as the messages have it. */
    private fun twitchTime(): Long = now().let { incoming.onTwitchClock(it) ?: it }

    /** What reconnects and late JOINs have to catch up on; see [MissedMessages]. */
    private val missed: MissedMessages = MissedMessages(
        buffers,
        notices,
        worker,
        messageLimit = { settings.value.messageLimit },
        lastLive = incoming::lastLive,
        fetch = ::askHistory,
        // A channel that had no messages before the gap has trimmed none either.
        merge = { channel, lines -> mergeHistory(channel, lines, missedOnly = missed.hadMessages(channel)) },
    )

    private val outgoing = OutgoingMessages(
        irc = irc,
        builder = builder,
        rooms = rooms,
        incoming = incoming,
        buffers = buffers,
        modLog = modLog,
        penalized = penalized,
        chatters = chatterRegistry,
        execute = commands::execute,
        settings = settings,
        nicknames = nicknames,
        account = { auth.account },
        say = ::system,
        pinChanged = { pins.refresh(it) },
        scope = scope,
        worker = worker,
    )

    private val _refused = MutableSharedFlow<Refusal>(extraBufferCapacity = 8)
    /** Messages of the user's that Twitch just refused, one event per refusal. */
    val refused: SharedFlow<Refusal> = _refused

    // Room for a raid's worth; the notifications combine them (see ChatService).
    private val _mentionEvents = MutableSharedFlow<MentionEvent>(extraBufferCapacity = 256)
    /** Mentions in channels the user is not looking at, live or missed while the connection was down. */
    val mentionEvents: SharedFlow<MentionEvent> = _mentionEvents

    private val _allMentions = MutableSharedFlow<MentionEvent>(extraBufferCapacity = 32)
    /** Every mention, including those in the open channel, for feedback on screen. */
    val allMentions: SharedFlow<MentionEvent> = _allMentions

    // The inbox is stored one write at a time, and a burst must wait for it instead of being dropped
    // like a full SharedFlow drops. Mentions and whispers are rare enough for an unbounded queue.
    private val _inboxChanges = Channel<InboxChange>(Channel.UNLIMITED)
    /**
     * For the inbox: every mention, live or missed while the connection was down, and what was
     * answered elsewhere. In one flow, so that only the mentions before an answer become read. Each
     * is delivered once, so it has one collector.
     */
    val inboxChanges: Flow<InboxChange> = _inboxChanges.receiveAsFlow()

    /** The [MentionEvent.number] of the newest mention. Worker only. */
    private var newestMention = 0L

    /** Per channel, the [newestMention] at the time the user last wrote there on another device. */
    private val answeredUpTo = ConcurrentHashMap<String, Long>()

    /** The same by Twitch's clock, for mentions the history only brings afterwards; of [unreadOwner]. Worker only. */
    private val answeredAt = HashMap<String, Long>()

    /** By shared id, the mentions whose alert waits for a copy to come on screen; see [alert]. Worker only. */
    private val waitingAlerts = HashMap<String, Job>()

    private val _whispers = Channel<WhisperForInbox>(Channel.UNLIMITED)
    /**
     * Whispers, each with the account it was sent to as [InboxWhisper.owner], for the inbox, which
     * is their one collector. They come over EventSub with `user:read:whispers` and over IRC with
     * `whispers:read`; older logins lack the first. One may come again, with the emotes only IRC's
     * copy carries. One channel for both, so the emotes never come before their whisper.
     */
    val whispers: Flow<WhisperForInbox> = _whispers.receiveAsFlow()

    private val _connectionStatus = MutableStateFlow<ChatStatus?>(null)
    /** Set while not connected, and after a reconnect until the history has filled the gap. */
    val connectionStatus: StateFlow<ChatStatus?> = _connectionStatus

    private val _historyLoading = MutableStateFlow<Set<String>>(emptySet())
    /** The channels whose recent messages are loading for the first time. */
    val historyLoading: StateFlow<Set<String>> = _historyLoading

    /** Channels whose recent messages could not be loaded, and why; tried again on the next connect at the latest. */
    private val historyMissing: MutableMap<String, Throwable> = ConcurrentHashMap()

    private val _historyAnswered = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** Whether the history service answered when it was last asked about a channel. Without an entry it was not asked. */
    val historyAnswered: StateFlow<Map<String, Boolean>> = _historyAnswered

    /** Channels whose JOIN Twitch has confirmed on this connection. */
    val confirmedJoins: StateFlow<Set<String>> get() = irc.confirmedJoins

    private val _historyFailed = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** A channel whose recent messages could not be loaded. */
    val historyFailed: SharedFlow<String> = _historyFailed

    private val _gapsFilled = MutableSharedFlow<GapFilled>(extraBufferCapacity = 64)
    /** Channels where the history after a reconnect brought messages that were missed. */
    val gapsFilled: SharedFlow<GapFilled> = _gapsFilled

    private val _unreadMentions = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadMentions: StateFlow<Map<String, Int>> = _unreadMentions

    /** The user id whose mentions [unreadMentions] counts; touched only on [worker]. */
    private var unreadOwner: String? = null

    /** New messages per channel since the user last looked. */
    val unreadMessages: StateFlow<Map<String, Int>> get() = buffers.unreadMessages

    /** See [MessageBuffers.channelsWithNews]. */
    val channelsWithNews: StateFlow<Set<String>> get() = buffers.channelsWithNews

    /**
     * The chat screen's page: a channel or a combined chat key. A bubble reads its own channel and
     * does not touch this.
     */
    val activePage = MutableStateFlow<String?>(null)

    fun start() {
        scope.launch(worker) {
            irc.messages.collect {
                awaitBlockList()
                val channel = it.channel
                if (channel != null && channel !in joinedChannels) return@collect
                incoming.arrived(it)
                val waiting = channel?.let(held::get)
                // ROOMSTATE brings the channel id, which the emotes are loaded by.
                if (waiting == null || it.command == "ROOMSTATE") incoming.handle(it)
                else {
                    waiting += it
                    if (waiting.size >= MAX_HELD) release(channel)
                }
            }
        }
        scope.launch(worker) {
            events.collect {
                // Whispers go through the mute list too.
                awaitBlockList()
                onEvent(it)
            }
        }
        // The open unban requests, which EventSub keeps current, and the chatters for the name
        // suggestions of each channel once it is moderated and its id known, which ROOMSTATE brings
        // after USERSTATE.
        scope.launch {
            var known = emptySet<String>()
            combine(rooms.moderated, rooms.ready) { moderated, ready -> moderated intersect ready }.collect { moderated ->
                (moderated - known).forEach { channel ->
                    launch { askUntilAnswered(channel) { !unbanRequests.allowed || unbanRequests.load(channel) } }
                    launch { askUntilAnswered(channel) { !listsChatters || chattersIn(channel) != null } }
                }
                known = moderated
            }
        }
        // A mod no more, or another account: what only mods may see goes.
        scope.launch(worker) {
            rooms.moderated.collect {
                chatterRegistry.keepPresentOnly(it)
                pins.keepOnly(it)
                autoMod.keepOnly(it)
                suspicious.keepOnly(it)
                penalized.keepOnly(it)
                modActivity.keepOnly(it)
                unbanRequests.keepOnly(it)
            }
        }

        scope.launch(worker) {
            merge(auth.state, settings, blocked.list).collect { updateFilters() }
        }

        scope.launch(worker) {
            settings.map { it.messageLimit }.distinctUntilChanged().collect { buffers.trimAll(it) }
        }

        // Deleted messages are filtered when publishing, so showing them again needs a republish.
        scope.launch(worker) {
            combine(settings, rooms.moderated) { s, moderated -> s.showDeleted to moderated.takeIf { s.showDeletedWhereMod } }
                .distinctUntilChanged().drop(1).collect { buffers.republishAll() }
        }

        scope.launch(worker) {
            rules.collect { state = state.copy(filters = state.filters.copy(rules = RuleEngine(it))) }
        }

        scope.launch(worker) {
            settings.map { SpecialMessage.WatchStreak in it.specialMessages }.distinctUntilChanged()
                .collect { state = state.copy(filters = state.filters.copy(watchStreaks = it)) }
        }

        scope.launch(worker) {
            settings.map { it.whispersInChat }.distinctUntilChanged()
                .collect { state = state.copy(filters = state.filters.copy(whispersInChat = it)) }
        }

        scope.launch(worker) {
            settings.map { it.giftsInOneLine }.distinctUntilChanged()
                .collect { state = state.copy(filters = state.filters.copy(giftsInOneLine = it)) }
        }

        scope.launch(worker) {
            channelRepo.channels.collect { syncChannels(it) }
        }

        scope.launch(worker) {
            channelRepo.groups.collect { groups -> buffers.setGroups(groups.mapValues { it.value.channels }) }
        }

        // Emotes or badges arrived late: messages built without them are rebuilt.
        scope.launch(worker) {
            var previousEmotes = emptyMap<String?, Long>()
            var previousBadges = emptyMap<String?, Long>()
            combine(emotes.arrived, badges.arrived) { emotes, badges -> emotes to badges }
                .collect { (emotes, badges) ->
                    val changed = (
                        emotes.keys.filter { emotes[it] != previousEmotes[it] } +
                            badges.keys.filter { badges[it] != previousBadges[it] }
                        ).toSet()
                    previousEmotes = emotes
                    previousBadges = badges
                    if (changed.isNotEmpty()) buffers.rebuildAfterArrival(
                        if (null in changed) null else changed.filterNotNull().toSet(),
                    )
                }
        }

        scope.launch(worker) {
            irc.state.collect { state ->
                if (state != ConnectionState.Connected) incoming.connectionLost()
                if (state != ConnectionState.Connected && wasConnected) {
                    cancelCatchUps()
                    missed.connectionLost()
                    unbanReload?.cancel()
                }
                when (state) {
                    ConnectionState.Connected -> {
                        // Twitch refuses them to a guest, who may have logged in now.
                        if (auth.account != null) scope.launch { cheermotes.retryMissing() }
                        // Offline at the start, or the service was down: the network is back now.
                        val missing = historyMissing.keys.toSet()
                        if (wasConnected) {
                            cancelCatchUps()
                            // Channels opened while the connection was down.
                            missed.connectionLost()
                            if (!settings.value.loadHistory) missed.clear()
                            // A first load covers a channel where nothing was seen yet.
                            (missing + historyNotAsked).filterNot(missed::hadMessages).forEach(missed::forget)
                            _connectionStatus.value = ChatStatus.LoadingMissed
                            reloadUnbanRequests()
                        }
                        // The channel on screen first.
                        val channels = (missing + missed.channels().takeIf { wasConnected }.orEmpty()).sortedBy(::priority)
                        val answers = channels.associateWith { catchUp(it, firstLoad = it in missing) }
                        if (wasConnected) {
                            // The others wait for their JOIN, which nobody needs to see.
                            val shown = answers.filterKeys { priority(it) == 0 }.values
                            missedPill = scope.launch(worker) {
                                shown.joinAll()
                                _connectionStatus.compareAndSet(ChatStatus.LoadingMissed, null)
                            }
                        } else {
                            wasConnected = true
                            _connectionStatus.value = null
                        }
                    }
                    // A refused login is renewed, or the next account takes over.
                    ConnectionState.Connecting, ConnectionState.AuthFailed ->
                        _connectionStatus.value = if (wasConnected) ChatStatus.Reconnecting else ChatStatus.Connecting
                    ConnectionState.WaitingForNetwork -> _connectionStatus.value = ChatStatus.WaitingForNetwork
                    ConnectionState.Disconnected -> _connectionStatus.value = null
                }
            }
        }
    }

    /** Brings the filters in [state] up to date with the account, the settings and the block list. Worker only. */
    private fun updateFilters() {
        val account = auth.account
        val s = settings.value
        val words = FilterWords(account?.login.orEmpty(), account?.name.orEmpty(), account?.userId, s.mentionKeywords, s.muteKeywords, blocked.list.value)
        // Another setting or a token refresh must not send every message in memory through them again.
        if (words == filterWords) return
        filterWords = words
        val muted = MuteFilter(words.mute, words.blocked.logins)
        val current = state
        state = current.copy(
            login = words.login,
            owner = words.owner,
            filters = current.filters.copy(mentions = MentionMatcher(words.login, words.mention, words.shownName), muted = muted),
        )
        buffers.dropMuted(muted)
    }

    /**
     * Called before a message is built: has the block list kept on the phone in [state], or a
     * blocked person would show and notify until it is read. [BlockedUsersRepository.load] says how
     * long that can take; a logout ends the wait too. Worker only.
     */
    private suspend fun awaitBlockList() {
        val userId = auth.account?.userId ?: return
        if (filterWords?.let { it.owner == userId && it.blocked.owner == userId } == true || userId == noBlockListFor.value) return
        withTimeoutOrNull(BLOCK_LIST_WAIT_MS) {
            combine(auth.state, blocked.list, noBlockListFor) { _, list, without ->
                auth.account?.userId.let { it == null || it == list.owner || it == without }
            }.first { it }
        } ?: run { noBlockListFor.value = userId }
        updateFilters()
    }

    /** The messages of a channel, or of a combined chat by its key. */
    fun messages(page: String): StateFlow<List<ChatItem>> = buffers.messages(page)

    /**
     * Which channels go first when many start at once, for joining and loading: the one on screen
     * (or read last, before a window reported), then those that notify, then the rest.
     */
    fun priority(channel: String): Int {
        val last = channelRepo.lastChannel.value
        return when {
            windows.isWatching(channel) || channel == last ||
                last?.let { channelRepo.groups.value[it] }?.channels?.contains(channel) == true -> 0
            channel !in channelRepo.mutedChannels.value -> 1
            else -> 2
        }
    }

    /**
     * A chatter's 7TV badge or paint changed. 7TV tells only after their message arrived, so the
     * messages already shown get them too.
     */
    fun sevenTvStyleChanged(login: String, userId: String) = scope.launch(worker) {
        buffers.restyle(login, badges.sevenTvBadgeOf(userId), badges.paint(userId))
    }

    /** Adds an info line (e.g. 7TV activity), optionally followed by emote and text segments. */
    fun postNotice(channel: String, text: String, segments: List<Segment> = emptyList()) = scope.launch(worker) {
        buffers.add(ChatItem.notice(channel, text).copy(body = MessageBody.of(segments)))
    }

    /**
     * Loads the emotes of [channels] again from every provider switched on, and Twitch's badges and
     * cheermotes with them, and says in each chat whether all emote providers answered.
     */
    fun reloadEmotes(channels: List<String>) = scope.launch {
        val ids = channels.mapNotNull { rooms.id(it) }
        launch { badges.reloadTwitch(ids) }
        launch { cheermotes.reload(ids) }
        val failed = emotes.reload(ids, auth.account?.userId)
        val text = if (failed.isEmpty()) context.getString(R.string.emotes_reloaded)
        else context.getString(R.string.emotes_reloaded_without, failed.joinToString { it.label })
        channels.forEach { postNotice(it, text) }
    }

    fun clearUnread(channel: String) {
        _unreadMentions.update { it - channel }
        scope.launch(worker) { buffers.clearUnread(channel) }
    }

    /** The mentions [account] got in [channel] were read outside the chat, so its other new messages stay unread. */
    fun clearUnreadMentions(channel: String, account: String) = scope.launch(worker) {
        if (account == unreadOwner) _unreadMentions.update { it - channel }
    }

    /** The latest messages of one user in a channel, oldest first, for the user card. */
    suspend fun messagesFrom(channel: String, login: String, limit: Int = 30): List<ChatItem> =
        buffers.from(channel, login, limit)

    /** The messages of [page] as its chat shows them; see [MessageBuffers.shownIn]. */
    suspend fun shownIn(page: String): List<ChatItem> = buffers.shownIn(page)

    suspend fun search(pages: List<String>, search: ChatSearch, nicknames: Map<String, String>): List<SearchHit> =
        buffers.search(pages, search, nicknames)

    /** What the logged-in user last wrote in [channel], newest first, ready to go into the input. */
    suspend fun recentlySent(channel: String, limit: Int): List<String> {
        val login = auth.account?.login ?: return emptyList()
        // Read further back than [limit], since repeats are left out.
        return RecentlySent.texts(buffers.from(channel, login, limit * 10), limit)
    }

    /**
     * [saved] as chat lines, with Twitch's emotes from the message and the others from the
     * channel's lists; a channel not joined lacks those, and its 7TV, BTTV and FFZ emotes stay words.
     */
    suspend fun drawSaved(saved: List<SavedMessage>): List<ChatItem> = withContext(worker) {
        saved.map { message ->
            // Up to 500 rows on the worker that also takes in the chat: incoming messages get
            // their turn between rows, and a newer drawing cancels this one.
            yield()
            builder.buildFetched(
                channel = message.channel,
                channelId = rooms.id(message.channel),
                id = message.id,
                login = message.login,
                displayName = message.displayName,
                userId = null,
                text = message.text,
                emotesTag = message.emotesTag(),
                timestamp = message.timestamp,
            ).let { if (message.action) it.copy(kind = MessageKind.Action) else it }.also { it.body.prepare() }
        }
    }

    /**
     * The text of each of [whispers] by its id, drawn with emotes; see [MessageBuilder.whisperSegments].
     * One in [drawnBefore] drawn from the same text and emotes is kept, so a new whisper draws only
     * itself and the bubbles on screen keep their segments.
     */
    suspend fun drawWhispers(whispers: List<InboxWhisper>, drawnBefore: Map<String, DrawnWhisper>): Map<String, DrawnWhisper> =
        withContext(worker) {
            whispers.associate { whisper ->
                whisper.id to (
                    drawnBefore[whisper.id]?.takeIf { it.isOf(whisper) } ?: run {
                        // As in drawSaved: up to a thousand rows, and the chat takes its turn between them.
                        yield()
                        DrawnWhisper(whisper.text, whisper.emotes, whisper.outgoing, builder.whisperSegments(whisper.text, whisper.emotes, whisper.outgoing))
                    }
                    )
            }
        }

    /** The newest messages in memory across all channels, oldest first, for trying a rule on. */
    suspend fun newestMessages(limit: Int): List<ChatItem> = buffers.newest(limit)

    suspend fun messagesInMemory(): Int = buffers.totalMessages()

    /** Display names of recently active chatters, most recent first, without blocked people. */
    suspend fun chatters(channel: String): List<String> = withContext(worker) {
        chatterRegistry.names(channel, without = blocked.list.value.logins)
    }

    /** Like [chatters], each person with their login. Blocked people too, as commands such as /unblock want them. */
    suspend fun people(channel: String): List<KnownChatter> = withContext(worker) {
        chatterRegistry.people(channel)
    }

    /** [chatters] of every open channel, each name once. */
    suspend fun chattersEverywhere(): List<String> = withContext(worker) {
        buffers.channels().flatMap { chatterRegistry.names(it, without = blocked.list.value.logins) }.distinctBy { it.lowercase() }
    }

    /** [ChatterRegistry.people] of every open channel, each person once. */
    suspend fun knownChatters(): List<KnownChatter> = withContext(worker) {
        buffers.channels().flatMap { chatterRegistry.people(it) }.distinctBy { it.login }
    }

    /** See [OutgoingMessages.send]. */
    suspend fun send(
        channel: String,
        input: String,
        replyTo: ChatItem?,
        sendId: String = UUID.randomUUID().toString(),
        account: String? = auth.account?.userId,
    ): SendResult = outgoing.send(channel, input, replyTo, sendId, account)

    /**
     * Like [send], for a message written while nobody looks at the chat: waits up to [maxWaitMs]
     * for the connection and for Twitch to have confirmed [channel]. Both, as a channel stays ready
     * while a lost connection comes back.
     */
    suspend fun sendOnceConnected(
        channel: String,
        input: String,
        replyTo: ChatItem?,
        sendId: String = UUID.randomUUID().toString(),
        account: String?,
        maxWaitMs: Long,
        onSent: (Deferred<TwitchAnswer>) -> Unit = {},
    ): SendResult {
        fun writable(state: ConnectionState, ready: Set<String>) = state == ConnectionState.Connected && channel in ready
        // Looked at first: with no time left to wait, it still goes out if nothing is in its way.
        val connected = writable(irc.state.value, rooms.ready.value) ||
            withTimeoutOrNull(maxWaitMs) { combine(irc.state, rooms.ready, ::writable).first { it } } != null
        return if (connected) outgoing.send(channel, input, replyTo, sendId, account, onSent) else SendResult.NotConnected
    }

    /**
     * Like [sendOnceConnected], and waits for Twitch's answer too, both together up to [maxWaitMs].
     * A message that could not go out counts as refused.
     */
    suspend fun sendAndHearBack(channel: String, input: String, account: String?, maxWaitMs: Long): TwitchAnswer = coroutineScope {
        // Not a timeout around it all: without time left, a message that can go out at once still does.
        val timeUp = launch { delay(maxWaitMs) }
        // Stays null for a command, which comes back with its result.
        var answer: Deferred<TwitchAnswer>? = null
        val result = sendOnceConnected(channel, input, replyTo = null, account = account, maxWaitMs = maxWaitMs, onSent = { answer = it })
        val heard = if (result == SendResult.Ok) {
            answer?.let { select { it.onAwait { answer -> answer }; timeUp.onJoin { TwitchAnswer.None } } } ?: TwitchAnswer.Taken
        } else {
            TwitchAnswer.Refused
        }
        timeUp.cancel()
        heard
    }

    /** See [OutgoingMessages.runCommand]. */
    fun runCommand(channel: String, command: ChatCommand, account: Account? = auth.account): Deferred<CommandOutcome> =
        outgoing.runCommand(channel, command, account)

    /**
     * Asks Twitch to switch the chat modes of [channel] to [modes]. ROOMSTATE then shows all but the
     * delay for non-mods, which is kept here once Twitch took it.
     */
    fun changeChatModes(channel: String, modes: RoomState) {
        val current = rooms.states.value[channel] ?: RoomState()
        val changes = ChatModes.changes(current, modes)
        if (changes.isEmpty()) return
        val outcome = runCommand(channel, ChatCommand.Settings(changes))
        if (modes.nonModDelay != current.nonModDelay) scope.launch(worker) {
            if (outcome.await().worked && channel in joinedChannels) rooms.setNonModDelay(channel, modes.nonModDelay)
        }
    }

    /**
     * Asks Twitch for the delay for non-mods in [channel], which ROOMSTATE leaves out. Twitch only
     * tells a mod, so a failure is only logged.
     */
    fun loadNonModDelay(channel: String) = scope.launch {
        val account = auth.account ?: return@launch
        val channelId = rooms.id(channel) ?: return@launch
        val seconds = runCatchingCancellable {
            helix.nonModChatDelay(channelId, account.userId)
        }.getOrElse { e ->
            AppLog.d(TAG, "No chat delay for ${AppLog.channel(channel)}: ${e.message}")
            return@launch
        }
        withContext(worker) {
            if (channel in joinedChannels && auth.account?.userId == account.userId) rooms.setNonModDelay(channel, seconds)
        }
    }

    /**
     * Sets [login] to monitored or restricted in [channel], or back, as [account]. The card shows the
     * new status once Twitch took it, also where EventSub does not report it.
     */
    fun setLowTrust(channel: String, login: String, status: LowTrust, account: Account?): Deferred<CommandOutcome> {
        val known = suspicious.flagged.value[channel]?.get(login.lowercase())?.status
        val command = when (status) {
            LowTrust.Off -> ChatCommand.Unmonitor(login, restricted = known == LowTrust.Restricted)
            else -> ChatCommand.Monitor(login, restricted = status == LowTrust.Restricted)
        }
        val outcome = runCommand(channel, command, account)
        scope.launch(worker) { if (outcome.await().worked) suspicious.onChanged(channel, login, status) }
        return outcome
    }

    /** A restricted chatter's message, which only EventSub brings; hidden like any other by the mute list and rules. */
    private fun addWithheld(item: ChatItem) {
        val current = state.filters
        if (current.hides(item)) return
        val shown = current.rules.apply(item) ?: return
        incoming.rememberChatter(shown.channel, shown)
        buffers.add(shown)
        if (!windows.isWatching(shown.channel)) buffers.countUnread(shown.channel)
    }

    /**
     * Lets a message AutoMod holds into the chat or denies it. If Twitch did not take it, the chat says
     * why and the line offers it again, unless trying again cannot help.
     */
    fun resolveHeld(item: ChatItem, allow: Boolean) = scope.launch(worker) {
        // Shown before a switch: the next account was not asked about it.
        val account = auth.account?.takeIf { it.userId == item.autoMod?.owner } ?: return@launch
        val hold = autoMod.decide(item) ?: return@launch
        val refusal = commands.resolveHeld(hold.messageId, allow, account)
        when {
            refusal == null -> autoMod.decided(hold, item.channel, allow, by = account.displayName.ifEmpty { account.login })
            else -> {
                system(item.channel, refusal.text)
                if (refusal.worthRetrying) autoMod.reopen(hold, item.channel) else autoMod.close(hold, item.channel)
            }
        }
    }

    /** Drops all buffers, e.g. after logout. */
    fun reset() = scope.launch(worker) {
        buffers.clearAll()
        chatterRegistry.clear()
        rooms.clear()
        incoming.clear()
        missed.clear()
        sharedChats.clear()
        threads.clear()
        pins.clear()
        rewards.clear()
        autoMod.clear()
        suspicious.clear()
        penalized.clear()
        modActivity.clear()
        unbanRequests.clear()
        modLog.clear()
        ownHolds.clear()
        channelChanges.clear()
        raids.clear()
        firstLoads.values.forEach { it.cancel() }
        firstLoads.clear()
        cancelCatchUps()
        historyNotAsked.clear()
        notCaughtUp.clear()
        openedAt.clear()
        _historyLoading.value = emptySet()
        held.clear()
        historyMissing.clear()
        _historyAnswered.value = emptyMap()
        listLoads.clear()
        joinedChannels = emptyList()
        // What comes after a logout is a first load, and nothing is missed in channels that start empty.
        wasConnected = false
        _unreadMentions.value = emptyMap()
        unreadOwner = null
    }

    /**
     * Joins all channels again. Called after login and on every account switch, so what Twitch said
     * about the previous account (a timeout, a mod badge, which channels answered) goes first. Of
     * the lists of channels loaded before, only the follower emotes depend on the account.
     */
    fun resync(): Job {
        threads.forgetOtherAccount()
        return scope.launch(worker) {
            countUnreadFor(auth.account?.userId)
            // The previous account's whispers are not the new one's to see or answer.
            buffers.dropWhispers()
            rooms.clear()
            joinedChannels = emptyList()
            val loadedBefore = listLoads.keys.toSet()
            syncChannels(channelRepo.channels.value)
            loadFollowerEmotes(loadedBefore)
        }
    }

    /** Those on screen first, as OkHttp asks in the order they come. Worker only. */
    private fun loadFollowerEmotes(channelIds: Set<String>) {
        // Before the account is read, and before the wait below, in which it can change.
        val account = emotes.accountChanges
        val userId = auth.account?.userId ?: return
        channelIds.mapNotNull { id -> listLoads[id]?.let { id to it } }
            .sortedBy { (id, _) -> rooms.channelOf(id)?.let(::priority) ?: Int.MAX_VALUE }
            .forEach { (id, load) ->
                scope.launch {
                    // The emotes of a channel whose lists are still loading have no place yet.
                    load.join()
                    emotes.loadFollowerEmotes(id, userId, account)
                }
            }
    }

    /**
     * Starts the unread mention counts over when they are another account's. Called on the next
     * mention too, which can arrive before [resync] runs after a switch.
     */
    private fun countUnreadFor(account: String?) {
        if (account == unreadOwner) return
        unreadOwner = account
        answeredAt.clear()
        _unreadMentions.value = emptyMap()
    }

    private fun syncChannels(list: List<String>) {
        if (!auth.canRead) return
        val added = list - joinedChannels.toSet()
        val removed = joinedChannels - list.toSet()
        joinedChannels = list
        if (added.isNotEmpty() || removed.isNotEmpty()) {
            AppLog.i(TAG, "Channels: ${added.size} added, ${removed.size} removed, ${list.size} open")
        }
        val removedIds = removed.mapNotNull { rooms.id(it) ?: channelRepo.idOf(it) }
        removed.forEach { ch ->
            irc.part(ch)
            buffers.close(ch)
            incoming.forgetGifts(ch)
            chatterRegistry.remove(ch)
            rooms.forget(ch)
            sharedChats.forget(ch)
            pins.forget(ch)
            autoMod.forget(ch)
            suspicious.forget(ch)
            penalized.forget(ch)
            modActivity.forget(ch)
            unbanRequests.forget(ch)
            channelChanges.forget(ch)
            raids.forget(ch)
            firstLoads.remove(ch)?.cancel()
            catchUps.remove(ch)?.cancel()
            historyNotAsked.remove(ch)
            notCaughtUp.remove(ch)
            openedAt.remove(ch)
            held.remove(ch)
            _historyLoading.update { it - ch }
            missed.forget(ch)
            historyMissing.remove(ch)
            _historyAnswered.update { it - ch }
            _unreadMentions.update { it - ch }
        }
        val keptIds = list.mapNotNullTo(HashSet()) { rooms.id(it) ?: channelRepo.idOf(it) }
        removedIds.filterNot { it in keptIds }.forEach { id ->
            val keepBadges = buffers.usesBadgeChannel(id) || sharedChats.sessions.value.values.any { id in it }
            val load = listLoads.remove(id)
            if (!keepBadges) {
                load?.cancel()
                badges.removeChannel(id)
            }
            cheermotes.removeChannel(id)
            // Version changes resync 7TV after the room and its subscriptions have been removed.
            emotes.removeChannel(id)
        }
        val toLoad = added.filter { it !in firstLoads }
        // One the user just added opens next, only after another request.
        val opensNext = wasConnected && toLoad.size == 1
        toLoad.forEach { ch ->
            // Only channels that load: loading is what lets them go again.
            held[ch] = ArrayList()
            // Before the load, so the user does not look at an empty screen while the ids and emotes load.
            announceHistory(ch)
            if (settings.value.loadHistory) historyNotAsked.add(ch)
            openedAt[ch] = now()
            // [startLoads] starts it; it is known here already, so a channel removed before that never loads.
            firstLoads[ch] = scope.launch(start = CoroutineStart.LAZY) { loadChannelData(ch, opensNext) }
        }
        added.forEach { ch ->
            irc.join(ch)
            buffers.open(ch)
            tellIfNotOpened(ch)
        }
        if (toLoad.isNotEmpty()) {
            val loads = toLoad.associateWith(firstLoads::getValue)
            scope.launch { startLoads(loads) }
        }
    }

    /**
     * Twitch does not say that a channel does not exist or is suspended, it only never answers the
     * JOIN: without a line the chat would stay empty for no reason. Where it does say something,
     * like that the user is banned, or the history has messages, the chat is not empty.
     */
    private fun tellIfNotOpened(channel: String) = scope.launch(worker) {
        val opened = openedAt[channel]
        val answered = irc.state.mapLatest { state ->
            if (state != ConnectionState.Connected) awaitCancellation()
            withTimeoutOrNull(joinAnswerMs()) { irc.confirmedJoins.first { channel in it } } != null
        }.first()
        if (answered || channel !in joinedChannels || openedAt[channel] != opened) return@launch
        if (buffers.findLast(channel) { it.whisper == null } == null) system(channel, notices.chatNotOpened(channel))
    }

    /** The time all JOINs take. */
    private fun joinAnswerMs() = JOIN_ANSWER_MS + channelRepo.channels.value.size * MS_PER_JOIN

    /**
     * Loads channels in the order of [priority], each group with a head start on the next: a request
     * only runs once five to the same host are done, so the channel on screen would otherwise wait
     * behind all the others.
     */
    private suspend fun startLoads(loads: Map<String, Job>) {
        // The ids of the last start, read alongside the login: waiting for them is quicker than
        // asking Twitch, and without a login waiting for each ROOMSTATE.
        channelRepo.loadCache()
        val unknown = loads.keys.filter { rooms.id(it) == null && channelRepo.idOf(it) == null }
        if (unknown.isNotEmpty()) channelRepo.refreshUsers(unknown)
        loads.keys.groupBy(::priority).toSortedMap().values.forEach { group ->
            val started = group.map(loads::getValue).onEach { it.start() }
            // Only a head start: a history service that does not answer would hold up the rest.
            withTimeoutOrNull(HEAD_START_MS) { started.joinAll() }
        }
    }

    /**
     * Emotes and badges first, then history, so old messages render with emotes. The history
     * downloads meanwhile; only putting it in waits, and only for a moment: an unreachable provider
     * does not refuse, it times out, which once meant twenty seconds of empty channel. Emotes that
     * arrive later are put into the messages afterwards.
     *
     * A channel neither on screen nor joined by then leaves its history to [loadHistory], so the next
     * channels need not wait for that.
     */
    private suspend fun loadChannelData(channel: String, opensNext: Boolean) {
        var historyLater = false
        try {
            if (channel !in channelRepo.channels.value) return
            // Without a login Twitch's API tells no ids, so a channel new to the app waits for its
            // ROOMSTATE; without the id its history would come before its emotes.
            val id = rooms.id(channel) ?: channelRepo.idOf(channel)
                ?: withTimeoutOrNull(ROOM_ID_WAIT_MS) { rooms.states.first { channel in it } }?.let { rooms.id(channel) }
            coroutineScope {
                var joined = false
                val history = if (settings.value.loadHistory) {
                    async {
                        joined = !opensNext && awaitJoinUnlessUrgent(channel)
                        requestHistory(channel)
                    }
                } else null
                if (id != null && !awaitChannelLists(channel, id, history)) {
                    history?.cancel()
                    return@coroutineScope
                }
                withContext(worker) { release(channel) }
                if (channel in historyNotAsked) {
                    history?.cancel()
                    historyLater = true
                    return@coroutineScope
                }
                history?.await()?.let { withContext(worker) { mergeFirstLoad(channel, it, joined) } }
            }
        } finally {
            // Does not run in a cancelled load: the channel is gone, or loading again by now.
            withContext(worker) {
                release(channel)
                if (historyLater && channel in joinedChannels) firstLoads[channel] = scope.launch { loadHistory(channel) }
                else historyDone(channel)
            }
        }
    }

    /**
     * Starts loading [channel]'s emotes and badges and waits a moment for them, so the history does
     * not make the chat jump when they arrive. False when the channel was left meanwhile.
     */
    private suspend fun awaitChannelLists(channel: String, id: String, history: Deferred<List<String>?>?): Boolean {
        channelRepo.rememberId(channel, id)
        // The emotes of the last start: messages can show right away.
        val kept = withContext(io) { emotes.restoreChannel(id) }
        if (kept) withContext(worker) { release(channel) }
        val listLoad = withContext(worker) {
            if (channel !in joinedChannels) return@withContext null
            rooms.setId(channel, id)
            loadEmotesAndBadges(id)
        } ?: return false
        if (!kept) {
            withTimeoutOrNull(EMOTES_BEFORE_HISTORY_MS) { listLoad.join() }
            return true
        }
        // New emotes are put into the messages later, cheermotes are not: a history with cheers
        // waits for them too.
        withTimeoutOrNull(BADGES_BEFORE_HISTORY_MS) {
            listLoad.badges.join()
            if (history?.await().orEmpty().any { BITS_TAG in it }) listLoad.cheermotes.join()
        }
        return true
    }

    /** Lets the messages [held] for [channel] through, in the order they came. Worker only. */
    private fun release(channel: String) {
        held.remove(channel)?.forEach(incoming::handle)
    }

    private fun loadEmotesAndBadges(channelId: String): ListLoad = listLoads.computeIfAbsent(channelId) {
        val emoteLoad = scope.launch { emotes.loadChannel(channelId, auth.account?.userId) }
        scope.launch {
            emoteLoad.join()
            emotes.loadFollowerEmoteOwner(channelId)
        }
        ListLoad(
            emotes = emoteLoad,
            badges = scope.launch { badges.loadChannel(channelId) },
            cheermotes = scope.launch { cheermotes.loadChannel(channelId) },
        )
    }

    private class ListLoad(private val emotes: Job, val badges: Job, val cheermotes: Job) {
        suspend fun join() = joinAll(emotes, badges, cheermotes)

        fun cancel() = listOf(emotes, badges, cheermotes).forEach { it.cancel() }
    }

    /**
     * Who is in [channel]'s chat right now, as Twitch lists them where the user moderates and
     * refuses to elsewhere; null when it did not say. Also what name autocomplete offers from then on.
     */
    suspend fun chattersIn(channel: String): ChatterList? {
        // Right after a start the page can open before the channel's ROOMSTATE.
        val channelId = rooms.id(channel) ?: channelRepo.idOf(channel) ?: return null
        val account = auth.account ?: return null
        // Without the scope Twitch would just answer with a 401.
        if (!TwitchScopes.allows(account.scopes, CHATTERS_SCOPE)) return null
        val fetched = runCatchingCancellable {
            helix.chatters(channelId, account.userId)
        }.getOrElse { e ->
            AppLog.d(TAG, "No chatter list for ${AppLog.channel(channel)}: ${e.message}")
            return null
        }
        val names = fetched.users.associate { it.userLogin.lowercase() to it.userName.ifEmpty { it.userLogin } }
        withContext(worker) {
            // The list is what this account may see: after a switch or logout it is not kept.
            if (channel in joinedChannels && auth.account?.userId == account.userId) {
                chatterRegistry.setPresent(channel, names)
            }
        }
        return ChatterList(names.map { (login, name) -> ChatterList.Entry(login, name) }, fetched.total)
    }

    /** For lists of a moderated [channel] that nothing else would ask for again until a restart. */
    private suspend fun askUntilAnswered(channel: String, ask: suspend () -> Boolean) {
        for (wait in MOD_LIST_RETRIES_MS) {
            if (ask()) return
            delay(wait)
            if (channel !in rooms.moderated.value) return
        }
        ask()
    }

    /**
     * EventSub doesn't tell of the unban requests that came in or were answered while it was gone,
     * alone or with the chat connection. One that keeps dropping asks for none until it holds, and
     * where both are back within that time, each channel is asked for once.
     */
    private fun reloadUnbanRequests() {
        unbanReload?.cancel()
        unbanReload = scope.launch {
            delay(CONNECTION_HOLDS_MS)
            if (!unbanRequests.allowed) return@launch
            rooms.moderated.value.sortedBy(::priority).forEach { channel ->
                launch { askUntilAnswered(channel) { unbanRequests.load(channel) } }
                delay(BETWEEN_UNBAN_LOADS_MS)
            }
        }
    }

    /** Whether the login lets Chatter list who is in a chat; older logins do not. */
    val listsChatters: Boolean get() = TwitchScopes.allows(auth.account?.scopes, CHATTERS_SCOPE)

    /**
     * Loads recent messages from the recent-messages service, after the JOIN of [channel] if it can
     * wait, and merges them by time. The gap after a reconnect is up to [missed]. [announceHistory] put
     * the channel into [historyLoading]; it leaves it here, however the load ends.
     */
    private suspend fun loadHistory(channel: String, canWait: Boolean = true) {
        try {
            if (!settings.value.loadHistory) return
            val joined = canWait && awaitJoinUnlessUrgent(channel)
            val lines = requestHistory(channel) ?: return
            withContext(worker) { mergeFirstLoad(channel, lines, joined) }
        } finally {
            // Does not run in a cancelled load, see [loadChannelData].
            withContext(worker) { historyDone(channel) }
        }
    }

    private fun historyDone(channel: String) {
        historyNotAsked.remove(channel)
        _historyLoading.update { it - channel }
        if (catchUps[channel]?.isActive == true) return
        catchUps[channel] = scope.launch(worker) {
            retryFirstLoad(channel)
            fillOnceJoined(channel)
        }
    }

    private fun mergeFirstLoad(channel: String, lines: List<String>, joined: Boolean) {
        if (channel !in joinedChannels) return
        mergeHistory(channel, lines, missedOnly = false)
        missed.firstLoaded(channel, lines, joined)
    }

    /** Waits until everything written in [channel] from now on arrives by itself, and the history service has the rest. */
    private suspend fun awaitJoin(channel: String) {
        do {
            irc.confirmedJoins.first { channel in it }
            val lost = withTimeoutOrNull(HISTORY_LAG_MS) { irc.confirmedJoins.first { channel !in it } }
        } while (lost != null)
    }

    /**
     * [awaitJoin], but false once [channel] should not wait for it: when somebody looks at it, or
     * after the time all JOINs take. Where the user is banned, Twitch never confirms one.
     */
    private suspend fun awaitJoinUnlessUrgent(channel: String): Boolean {
        if (priority(channel) == 0) return false
        return withTimeoutOrNull(joinAnswerMs()) {
            val joined = async { awaitJoin(channel) }
            val onScreen = launch { combine(windows.watched, channelRepo.lastChannel) { _, _ -> priority(channel) == 0 }.first { it } }
            select {
                joined.onAwait { true }
                onScreen.onJoin { false }
            }.also { coroutineContext.cancelChildren() }
        } ?: false
    }

    /**
     * The recent messages of [channel], or null when the service failed. It is often unavailable,
     * and an empty channel looks broken, so a failure is reported to [historyFailed], but not for each
     * [retry]. Null as well when the history turns out to be switched off.
     */
    private suspend fun requestHistory(channel: String, retry: Boolean = false): List<String>? {
        historyNotAsked.remove(channel)
        awaitSettings()
        if (!settings.value.loadHistory) return null
        val lines = runCatchingCancellable {
            askHistory(channel, MissedMessages.FIRST_LOAD).messages
        }.getOrElse { e ->
            AppLog.w(TAG, "History for ${AppLog.channel(channel)} failed: ${e.message}")
            withContext(worker) {
                if (channel in joinedChannels) {
                    historyMissing[channel] = e
                    if (!retry) _historyFailed.tryEmit(channel)
                }
            }
            return null
        }
        historyMissing.remove(channel)
        withContext(worker) { awaitBlockList() }
        return lines
    }

    private suspend fun askHistory(channel: String, limit: Int, after: Long? = null): RecentMessages {
        val answer = runCatchingCancellable { thirdParty.recentMessages(channel, limit, after) }
        withContext(worker) {
            if (channel in joinedChannels) _historyAnswered.update { it + (channel to answer.isSuccess) }
        }
        return answer.getOrThrow()
    }

    /**
     * Adds what the recent-messages service sent to [channel], marks what moderators deleted by
     * then, and returns what was not there yet. [missedOnly] leaves out what was trimmed from the
     * chat, for filling a gap. Worker only.
     */
    private fun mergeHistory(channel: String, lines: List<String>, missedOnly: Boolean): List<ChatItem> {
        if (channel !in joinedChannels) return emptyList()
        val current = state
        val (mentions, _, rules) = current.filters
        val history = HistoryLines(lines)
        val built = history.items { msg ->
            builder.build(msg, current.login, rooms.id(channel), mentions, historical = true)
                ?.takeIf { !incoming.leavesOut(it, current) }
                ?.let { rules.apply(it) }
                ?.also { incoming.rememberChatter(channel, it) }
        }
        // What was here before the drop may have been deleted since.
        buffers.markDeleted(channel, predicate = history::deletes)
        val items = if (missedOnly) buffers.neverIn(channel, built) else built
        incoming.sentBack(channel, items)
        val opened = openedAt[channel]?.let(incoming::onTwitchClock)
        val gapFrom = missed.missedFrom(channel)
        // Before it was opened nothing was missed, and a first load can bring more than the last gap.
        val missedFrom = if (missedOnly && gapFrom != null) maxOf(gapFrom, opened ?: gapFrom) else opened ?: gapFrom
        val fresh = incoming.addHistory(channel, items, missedFrom, current)
        // A gap only brings what the live chat missed; the whispers are there.
        if (!missedOnly) incoming.restoreWhispers(channel, storedWhispers(), current)
        AppLog.d(TAG, "Loaded ${items.size} recent message(s) for ${AppLog.channel(channel)}")
        items.firstNotNullOfOrNull { it.rewardId }?.let { rewards.seen(it, rooms.id(channel)) }
        scope.launch(worker) { pins.takeFromChat(channel) }
        // Old partner messages are marked like new ones. Whether a session is running is
        // decided by live messages only.
        val partners = sharedChats.unknown(items.mapNotNullTo(HashSet()) { it.sourceRoomId })
        if (partners.isNotEmpty()) scope.launch { describePartners(partners) }
        return fresh
    }

    /**
     * Has [channel] fetch what was said while the connection was down, or its whole history if the
     * [firstLoad] failed. Asked once after the JOIN; on screen, or if there is no waiting for the
     * JOIN, at once and once more after it. The returned job ends with the first answer.
     */
    private fun catchUp(channel: String, firstLoad: Boolean): Job {
        val answered = Job()
        val canWait = notCaughtUp.add(channel)
        if (firstLoad) announceHistory(channel)
        // Offline at the start, a retry waits for this connection and would load the same.
        catchUps[channel]?.cancel()
        catchUps[channel] = scope.launch(worker) {
            if (firstLoad) loadHistory(channel, canWait)
            else fillGap(channel, joined = canWait && awaitJoinUnlessUrgent(channel))
            notCaughtUp.remove(channel)
            answered.complete()
            retryFirstLoad(channel)
            fillOnceJoined(channel, report = !firstLoad)
        }.apply { invokeOnCompletion { answered.complete() } }
        return answered
    }

    /** A service that refused is not asked again before the next connect. */
    private suspend fun retryFirstLoad(channel: String) {
        for (wait in HISTORY_RETRIES_MS) {
            if (historyMissing[channel]?.isTransientFailure() != true) return
            delayRetry(wait)
            awaitJoin(channel)
            val lines = requestHistory(channel, retry = true) ?: continue
            mergeFirstLoad(channel, lines, joined = true)
        }
    }

    /**
     * What was written between an answer asked for early and the JOIN, or while the service was down.
     * It is often back within seconds, long before the next connect.
     */
    private suspend fun fillOnceJoined(channel: String, report: Boolean = false) {
        // A first load still missing covers the gap too.
        if (channel in historyMissing || !missed.hasGap(channel)) return
        awaitJoin(channel)
        fillGap(channel, joined = true, report)
        for (wait in HISTORY_RETRIES_MS) {
            if (!missed.hasGap(channel)) return
            delayRetry(wait)
            fillGap(channel, joined = true, report)
        }
    }

    /** With some jitter, so that not all channels ask a service that just came back at the same moment. */
    private suspend fun delayRetry(ms: Long) = delay(ms + Random.nextLong(ms / 2))

    /**
     * With [report] a channel where something was missed goes to [gapsFilled]; where nothing was,
     * a reconnect leaves no trace.
     */
    private suspend fun fillGap(channel: String, joined: Boolean, report: Boolean = true) {
        if (!settings.value.loadHistory) return
        val oldest = missed.fill(channel, joined).minOfOrNull { it.timestamp } ?: return
        if (report) _gapsFilled.tryEmit(GapFilled(channel, oldest))
    }

    private fun cancelCatchUps() {
        missedPill?.cancel()
        _historyLoading.update { it - catchUps.filterValues(Job::isActive).keys }
        catchUps.values.forEach { it.cancel() }
        catchUps.clear()
    }

    /** Asks Helix who a channel that just started sharing its chat shares it with. */
    private suspend fun loadSharedChat(channel: String) {
        val roomId = rooms.id(channel) ?: return
        val session = try {
            helix.sharedChatSession(roomId)
        } catch (e: Exception) {
            // Partners still show up one by one as their messages arrive.
            AppLog.d(TAG, "No Shared Chat session for ${AppLog.channel(channel)}: ${e.message}")
            return
        }
        val ids = session?.participants?.map { it.broadcasterId }.orEmpty()
        val unknown = withContext(worker) {
            sharedChats.setParticipants(channel, roomId, ids)
            sharedChats.unknown(ids - roomId)
        }
        describePartners(unknown)
    }

    /**
     * Name, picture and badges of Shared Chat partners. Their messages are drawn with the partner's
     * badges, since `source-badges` refers to the channel they were written in.
     */
    private suspend fun describePartners(ids: List<String>) {
        if (ids.isEmpty()) return
        withContext(worker) {
            // At start a joined channel may not be in [rooms] yet when another one's history names it.
            val known = rooms.knownIds().toSet() + joinedChannels.mapNotNull(channelRepo::idOf)
            ids.filter { id ->
                id !in known &&
                    (buffers.usesBadgeChannel(id) || sharedChats.sessions.value.values.any { id in it })
            }.forEach { id -> scope.launch(start = CoroutineStart.UNDISPATCHED) { badges.loadChannel(id, partner = true) } }
        }
        val users = try {
            helix.usersById(ids)
        } catch (e: Exception) {
            AppLog.w(TAG, "Shared Chat partners failed: ${e.message}")
            withContext(worker) { sharedChats.failed(ids) }
            return
        }
        val partners = users.map { ChatPartner(it.id, it.login, it.displayName, it.profileImageUrl.ifEmpty { null }) }
        withContext(worker) { sharedChats.described(partners) }
    }

    private fun onEvent(delivery: EventSubDelivery) {
        val event = delivery.event
        // Like one over IRC, a whisper that arrives just before an account switch still goes to its inbox.
        if (event is EventSubEvent.Whispered) return incoming.whisperFromEventSub(delivery.owner, event)
        // Delivered just before an account switch.
        if (delivery.owner != auth.account?.userId) return
        when (event) {
            // Without the chat connection its own return asks for them.
            EventSubEvent.GapEnded -> if (irc.state.value == ConnectionState.Connected) reloadUnbanRequests()
            is EventSubEvent.AutoModHeld -> {
                autoMod.onHeld(event, delivery.owner)
                scope.launch(worker) {
                    // Twitch's clock is an estimate that late messages can put back a little meanwhile.
                    delay(AutoModHolds.LIFETIME_MS + CLOCK_DRIFT_MS)
                    autoMod.expireLost()
                }
            }
            is EventSubEvent.AutoModResolved -> autoMod.onResolved(event)
            is EventSubEvent.Moderation -> rooms.channelOf(event.channelId)?.takeIf { it in rooms.moderated.value }?.let {
                modLog.fromEventSub(it, event.moderator, event.action)
                penalized.onModAction(it, event.action, byUser = event.moderatorId == delivery.owner)
                modActivity.record(it, event.moderator, event.action)
                raids.onModAction(it, event.action)
            }
            is EventSubEvent.OwnMessageHeld -> {
                val login = auth.account?.login ?: return
                rooms.channelOf(event.channelId)?.let { ownHolds.onHeld(it, event.messageId, event.text, login) }
            }
            is EventSubEvent.OwnMessageResolved -> rooms.channelOf(event.channelId)?.let { ownHolds.onResolved(it, event.messageId, event.status) }
            is EventSubEvent.SuspiciousMessage -> rooms.channelOf(event.channelId)?.takeIf { it in rooms.moderated.value }
                ?.let { suspicious.onMessage(it, event) }
            is EventSubEvent.LowTrustChanged -> rooms.channelOf(event.channelId)?.takeIf { it in rooms.moderated.value }
                ?.let { suspicious.onChanged(it, event.login, event.status) }
            is EventSubEvent.UnbanRequested -> rooms.channelOf(event.channelId)?.takeIf { it in rooms.moderated.value }
                ?.let { unbanRequests.onRequested(it, event) }
            is EventSubEvent.UnbanRequestResolved -> rooms.channelOf(event.channelId)?.let { unbanRequests.onResolved(it, event.requestId) }
            is EventSubEvent.ChannelUpdated -> rooms.channelOf(event.channelId)?.let { channel ->
                val change = channelChanges.changed(channel, event.title, event.category) ?: return@let
                change.title?.let { system(channel, context.getString(R.string.channel_new_title, it)) }
                change.category?.let { system(channel, context.getString(R.string.channel_new_category, it)) }
            }
            is EventSubEvent.Raided -> rooms.channelOf(event.channelId)?.let { channel ->
                if (!raids.onRaid(channel, event)) return@let
                val shown = channelRepo.info.value
                system(
                    channel,
                    context.getString(
                        R.string.chat_raid,
                        shown[channel]?.displayName ?: event.channelName,
                        shown[event.targetLogin]?.displayName ?: event.targetName,
                    ),
                )
            }
            is EventSubEvent.Whispered -> Unit
        }
    }

    /** A built mention: inbox and unread count. */
    private fun onMention(item: ChatItem, watched: Boolean, owner: String?) {
        // The inbox gets every mention; one seen arriving is already read. A missed one can be far up
        // in the open chat, so it stays unread until it is on screen.
        val readElsewhere = wasReadElsewhere(item)
        val mention = MentionEvent(item, seen = readElsewhere || (watched && !item.historical), owner = owner, number = ++newestMention)
        _inboxChanges.trySend(mention)
        _allMentions.tryEmit(mention)
        if (watched || readElsewhere) return
        // One matched for the previous account goes to its inbox only, like a late whisper: the
        // unread counts and the notifications are the active account's.
        if (owner == null || owner != auth.account?.userId) return
        countUnreadFor(owner)
        _unreadMentions.update { it + (item.channel to (it[item.channel] ?: 0) + 1) }
    }

    /** A mention's Shared Chat copy. The copies come in any order, and one seen counts for all of them. */
    private fun onMentionCopy(item: ChatItem, watched: Boolean, owner: String?, countedIn: String?) {
        val seen = watched && !item.historical
        _inboxChanges.trySend(MentionCopy(item, seen, owner))
        if (watched) waitingAlerts.remove(item.sharedId)?.cancel()
        if (countedIn == null) return
        // Its first copy came to a chat not on screen, so nothing on screen has reacted yet.
        _allMentions.tryEmit(MentionEvent(item, seen, owner = owner, number = newestMention))
        if (owner == null || owner != unreadOwner) return
        _unreadMentions.update { counts ->
            val others = (counts[countedIn] ?: return@update counts) - 1
            if (others > 0) counts + (countedIn to others) else counts - countedIn
        }
    }

    /**
     * Whether the user is, or will be, notified. While a chat that may show the same message is on
     * screen, the alert waits for its copy: only once that is there is it certain that no rule hides it.
     */
    private fun alert(item: ChatItem, owner: String?): Boolean {
        if (owner == null || owner != auth.account?.userId) return false
        // Muted channels and rules that silence still count mentions, without notifying.
        if (item.channel in channelRepo.mutedChannels.value || item.silenced != null || wasReadElsewhere(item)) return false
        // A number of its own: the copy from a Shared Chat partner can come after an answer there.
        val mention = MentionEvent(item, seen = false, owner = owner, number = ++newestMention)
        val shared = item.sharedId
        if (shared == null || !mayComeOnScreen(item)) return _mentionEvents.tryEmit(mention)
        waitingAlerts[shared] = scope.launch(worker) {
            delay(COPY_ON_SCREEN_WAIT_MS)
            waitingAlerts -= shared
            if (owner == auth.account?.userId && !windows.isWatching(item.channel)) _mentionEvents.tryEmit(mention)
        }
        return true
    }

    private fun mayComeOnScreen(shared: ChatItem): Boolean = windows.watched.value.any {
        it in sharedChats.sessions.value || (shared.sourceRoomId != null && rooms.id(it) == shared.sourceRoomId)
    }

    private fun onWroteElsewhere(channel: String, owner: String?, at: Long) {
        if (owner == null || !settings.value.readWhenWritingElsewhere) return
        AppLog.d(TAG, "Written in ${AppLog.channel(channel)} on another device, so its mentions are read")
        _inboxChanges.trySend(AnsweredElsewhere(channel, owner))
        // As in [onMention]: the counts and the notifications are the active account's.
        if (owner != auth.account?.userId) return
        _unreadMentions.update { it - channel }
        buffers.clearUnread(channel)
        answeredUpTo[channel] = newestMention
        answeredAt[channel] = at
        // One on screen has no notification but a bubble's, and taking that away would close the bubble.
        if (!windows.isWatching(channel)) onAnsweredElsewhere(channel)
    }

    /** Whether the history brings [item] only after the user wrote below it on another device. */
    private fun wasReadElsewhere(item: ChatItem): Boolean =
        item.historical && item.timestamp < (answeredAt[item.channel] ?: 0L)

    /** Whether the user wrote in the channel of [mention] on another device after it arrived. */
    fun isAnsweredElsewhere(mention: MentionEvent): Boolean = mention.number <= (answeredUpTo[mention.item.channel] ?: 0L)

    private fun onWhisper(whisper: InboxWhisper, watched: Boolean) {
        // One still arriving for the previous account goes to its inbox, unread and unannounced:
        // the whisper tab and the notifications are the active account's.
        val active = whisper.owner == auth.account?.userId
        // Read already if its conversation is open, and then no notification.
        _whispers.trySend(WhisperForInbox(whisper.copy(read = watched && active), announce = !watched && active))
    }

    /**
     * A whisper the user sent, shown in the chats too if its owner is still the active account.
     * The inbox records it separately, under the same id.
     */
    fun showSentWhisper(sent: SentWhisper) {
        val whisper = InboxWhisper.from(sent, displayName = sent.displayName ?: sent.login)
        scope.launch(worker) { incoming.sentWhisper(sent.owner, whisper) }
    }

    /** A line of the app's own in the chat; [link] follows the text, and can show as a card. */
    private fun system(channel: String, text: String, link: String? = null) {
        val line = ChatItem.notice(channel, text)
        buffers.add(if (link == null) line else line.copy(text = "$text $link", body = MessageBody.of(listOf(Segment.Link(link, link)))))
    }

    /** Shows that the history is loading. Only for a full load; the gap after a reconnect has its own status. */
    private fun announceHistory(channel: String) {
        if (settings.value.loadHistory) _historyLoading.update { it + channel }
    }

    private companion object {
        const val CHATTERS_SCOPE = "moderator:read:chatters"
        const val TAG = "ChatRepository"

        /** How long channels of one [priority] load before the next ones start. */
        const val HEAD_START_MS = 5_000L

        /**
         * How long after the JOIN the history is asked for: the service must have what was written
         * just before it. It gets about one message in 30 more than half a second late, and a few more
         * than two.
         */
        const val HISTORY_LAG_MS = 3_000L

        /** Twitch answers a JOIN within a second; the rest is for a slow connection or login. */
        const val JOIN_ANSWER_MS = 20_000L

        /** How far the estimate of Twitch's clock may fall back while a message is held. */
        const val CLOCK_DRIFT_MS = 10_000L

        /** Twitch takes 20 JOINs in ten seconds. */
        const val MS_PER_JOIN = 500L

        /** How long a channel new to the app waits for its id when Twitch's API cannot tell it. */
        const val ROOM_ID_WAIT_MS = 2_000L

        /** The waits before a list only mods may see is asked for again. */
        val MOD_LIST_RETRIES_MS = listOf(10_000L, 60_000L, 600_000L)

        /** Twitch sends the copies of a Shared Chat message within moments of each other. */
        const val COPY_ON_SCREEN_WAIT_MS = 1_000L

        const val CONNECTION_HOLDS_MS = 60_000L

        /** The waits before a history service that was down is asked again. */
        val HISTORY_RETRIES_MS = listOf(5_000L, 15_000L, 60_000L, 300_000L)

        /** So that many moderated channels are not all asked for at once. */
        const val BETWEEN_UNBAN_LOADS_MS = 500L

        /** Longer than a list takes to load from the phone at worst. */
        const val BLOCK_LIST_WAIT_MS = 3_000L

        /** In the tags of a message with a cheer. */
        const val BITS_TAG = "bits="

        /** How long the history waits for the badges when the emotes of the last start are there. */
        const val BADGES_BEFORE_HISTORY_MS = 500L

        /** At most this many messages wait for a channel's emotes; a busy channel's first seconds. */
        const val MAX_HELD = 500

        /** How long the history waits for the channel's emotes. */
        const val EMOTES_BEFORE_HISTORY_MS = 3_000L
    }
}
