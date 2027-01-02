package me.lesh.chatter.ui

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.lesh.chatter.AppContainer
import me.lesh.chatter.R
import me.lesh.chatter.ai.ModelFailure
import me.lesh.chatter.ai.ModelTrouble
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.EndedLogin
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.channels.BlockList
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.RemovedPage
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.ChatSearch
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.chat.GapFilled
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.chat.ModerationUndo
import me.lesh.chatter.chat.PinnedMessage
import me.lesh.chatter.chat.Raid
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.SearchHit
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.SlowWait
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.irc.awaitConnected
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.stats.YearStats
import me.lesh.chatter.ui.channels.ChannelPageController
import me.lesh.chatter.ui.channels.FollowedChannelOffers
import me.lesh.chatter.ui.chat.PlannedTime
import me.lesh.chatter.ui.chat.ReadMark
import me.lesh.chatter.ui.chat.ReadingPlaces
import me.lesh.chatter.ui.chat.canAnswer
import me.lesh.chatter.ui.chat.leftBehind
import me.lesh.chatter.ui.inbox.InboxNavigation
import me.lesh.chatter.ui.inbox.WhisperDrafts
import me.lesh.chatter.ui.picture.PictureEditing
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.settings.CrashOffer
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureRenderer
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import me.lesh.chatter.upload.UploaderSetup
import java.io.IOException
import java.util.Locale

/**
 * A message for the pill: a string resource and its argument, [fill], which stands out in it.
 * Resolved on screen, so a message that is up follows a language change.
 */
data class UiMessage(val text: Int, val fill: String? = null, val tone: PillTone = PillTone.Error)

/** A message to scroll to: [id] in [channel]'s chat. */
data class MessageJump(val channel: String, val id: String)

/**
 * What can lie over the chat, also several at once: [Screen] is another one, such as the settings,
 * [Picture] one shown full screen. A [UserCard] leaves some of the chat in sight, but people read
 * the card then.
 */
enum class ChatCover { Screen, Picture, UserCard }

/**
 * A catch-up summary of [count] messages in [page], growing while the model writes it. [trouble]
 * says why it stopped short; [leftOut] are the messages the safety check refused.
 */
data class CatchUpSummary(
    val page: String,
    val count: Int,
    val text: String = "",
    val leftOut: List<ChatItem> = emptyList(),
    val done: Boolean = false,
    val trouble: ModelTrouble? = null,
)

/** Something just done that the snackbar offers to take back; see [MainViewModel.undo]. */
sealed interface UndoOffer {
    /** Emits once there is nothing left to take back. */
    val withdrawn: Flow<Unit> get() = emptyFlow()
}

/** A just removed channel or combined chat, with the name it was shown under. */
class Removal(val name: String, val removed: RemovedPage) : UndoOffer

/** A ban or timeout given from the user card. */
class ModerationOffer(val undo: ModerationUndo) : UndoOffer {
    override val withdrawn: Flow<Unit> = undo.given?.replacedBy?.filterNotNull()?.map { } ?: emptyFlow()
}

/** A block from the user card. */
internal class BlockOffer(val block: TakenBlock, blockList: StateFlow<BlockList>) : UndoOffer {
    val name = block.user.displayName.ifEmpty { block.user.userLogin }
    private val owner = blockList.value.owner

    /** Once the person was unblocked elsewhere or the list is another account's. */
    override val withdrawn: Flow<Unit> =
        blockList.filter { list -> list.owner != owner || list.users.none { it.userId == block.user.userId } }.map { }
}

/**
 * What the chat window reads and does, and the requests that move between its screens. The other
 * screens have view models of their own; see [ScreenViewModels].
 */
class MainViewModel(
    private val c: AppContainer,
    savedState: SavedStateHandle,
    /**
     * True for a bubble's view model. A bubble lives in its notification, so it never clears that
     * notification, or it would close itself.
     */
    private val inBubble: Boolean = false,
) : ViewModel() {
    val authState = c.auth.state

    /** The user's Twitch id, for the supporter claim; GitHub Sponsors does not know it. */
    val ownTwitchId: String? get() = c.auth.account?.userId
    val ownLogin: String get() = c.auth.account?.login.orEmpty()

    /** Accounts whose login ended on its own; they can be logged in again or removed. */
    val endedLogins = c.auth.ended

    /** Accounts whose login ends within a week; see [me.lesh.chatter.auth.LoginTimes.endsSoon]. */
    val endingLogins = c.endingLogins
    val channels = c.channels.channels
    /** Channels and combined chats in the user's own order. */
    val pages = c.channels.pages
    /** [pages] as the pager and the title bar show them; see [me.lesh.chatter.channels.ChannelSorting]. */
    val sortedPages = c.channelSorting.pages
    /** Combined chats by their key in [pages]. */
    val groups = c.channels.groups
    val channelInfo = c.channels.info
    val customNames = c.channels.customNames
    val hiddenUnread = c.channels.hiddenUnread
    val lastChannel = c.channels.lastChannel
    val unreadMentions = c.chat.unreadMentions
    val unreadMessages = c.chat.unreadMessages
    val channelsWithNews = c.chat.channelsWithNews
    val settings = c.settings.settings
    val connection = c.irc.state
    val activePage = c.chat.activePage
    val modChannels = c.chat.rooms.moderated
    val powerSaveMode = c.powerSaveMode
    val glideWatch = c.glideWatch
    /** Whether Gemini Nano can write catch-up summaries on this phone. */
    val onDeviceModel = c.onDeviceModel.state
    val saveData = c.dataSaving.active
    val backgroundStop = c.backgroundHealth.lastStop
    val batteryRestrictions = c.backgroundHealth.restrictions
    val roomStates = c.chat.rooms.states
    val roles = c.chat.rooms.roles
    val subscribedChannels = c.chat.rooms.subscribed
    /** Channels where Twitch timed out or banned the user. */
    val penalties = c.chat.rooms.penalties
    /** The pinned message per channel, where the user moderates. */
    val pins = c.chat.pins.pins

    /** Pins the user put away; the next pin shows again. Message ids. */
    var hiddenPins by mutableStateOf(emptySet<String>())
        private set

    fun hidePin(pin: PinnedMessage) {
        hiddenPins = hiddenPins + pin.item.id
    }

    /** Monitored and restricted chatters where the user moderates, per channel by lowercase login. */
    val suspiciousChatters = c.chat.suspicious.flagged

    /** Who was seen timed out or banned where the user moderates, per channel by lowercase login. */
    val penalizedChatters = c.chat.penalized.penalties

    /** What the user does as a mod from a user card or a pin. */
    internal val moderation = ChatModeration(
        scope = viewModelScope,
        run = c.chat::runCommand,
        setStatus = { channel, login, status, account -> c.chat.setLowTrust(channel, login, status, account) },
        offerUndo = { offerUndo(ModerationOffer(it)) },
        tell = ::tell,
    )

    /** Lets the message AutoMod holds in [item] into the chat, or denies it. */
    fun resolveHeld(item: ChatItem, allow: Boolean) {
        c.chat.resolveHeld(item, allow)
    }

    /** Keeps the pin of [channel] current while the caller runs it, e.g. while it is on screen. */
    suspend fun followPin(channel: String) = c.chat.pins.follow(channel)

    /** Whether the login lets Chatter list who is in a chat; older logins do not. */
    val listsChatters: Boolean get() = c.chat.listsChatters

    /** Whether the login lets Chatter read and answer unban requests; older logins do not. */
    val answersUnbanRequests: Boolean get() = c.chat.unbanRequests.allowed

    /** The channel whose mod activity page is open over the chat; null while none is. */
    val openModActivity = MutableStateFlow<String?>(null)

    /** The channel whose chatter list is open over the chat; null while none is. */
    val openChatters = MutableStateFlow<String?>(null)

    /** Puts "@" and [who] into the input, to write in [channel]. */
    fun mentionName(channel: String, who: ChatterList.Entry) {
        if (settings.value.readOnly) return
        selectSendChannel(channel)
        autocomplete.insertMention(who.name, who.login)
    }

    /** Open unban requests where the user moderates, per channel, oldest first. */
    val unbanRequests = c.chat.unbanRequests.pending

    /** The channel whose unban requests are open over the chat; null while none is. */
    val openUnbanRequests = MutableStateFlow<String?>(null)

    /** Shared Chat partners of every channel currently sharing its chat. */
    val sharedChats = c.chat.sharedChats.sessions
    /** Name and picture of every Shared Chat partner seen so far, by channel id. */
    val chatPartners = c.chat.sharedChats.partners
    val blockedLogins = c.blocked.logins
    val nicknames = c.nicknames.nicknames
    val notes = c.notes.notes
    val savedMessages = c.saved.messages
    val snippets = c.saved.snippets
    val hiddenEmotes = c.hiddenEmotes.hidden
    val hiddenBadgeKinds = c.hiddenBadges.hiddenKinds
    /** Reward titles by reward id, in the user's own channel. */
    val rewardNames = c.chat.rewards.names

    /** Profile pictures by lower-case login; see [requestPictures]. */
    val userPictures = c.userPictures.urls

    /** Looks up the pictures of [logins], unless the data saver keeps images off. */
    fun requestPictures(logins: Collection<String>) {
        if (!saveData.value) c.userPictures.request(logins)
    }

    /** The inbox button's badge: mentions and whispers together. */
    val inboxUnread: StateFlow<Int> = combine(c.inbox.unreadCount, c.whisperInbox.unreadCount) { m, w -> m + w }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val releases = c.changelog.releases

    /** The year whose look back is open over everything else; null while none is. */
    val openRecap = MutableStateFlow<Int?>(null)

    fun openRecap(year: Int) {
        openRecap.value = year
        // Only the year being shown off: an older one from the stats page would bring the
        // confetti back for the current one.
        if (year == c.stats.stats.value.featuredRecap()) saveSetting { setRecapOpenedYear(year) }
    }

    fun closeRecap() {
        openRecap.value = null
    }

    /** What was counted in [year] so far, straight from the counter, without mentions by blocked people. */
    fun yearStats(year: Int): YearStats = c.stats.stats.value.year(year).withoutMentionsBy(blockedLogins.value)

    /**
     * The look back shown off from December 1 to January 10, with whether it was opened and whether
     * its card was hidden. Checked against the stored stats, which are at most minutes behind.
     */
    val featuredRecap: StateFlow<FeaturedRecap?> =
        combine(c.stats.stats, c.settings.recapOpenedYear, c.settings.recapHiddenYear) { stats, opened, hidden ->
            stats.featuredRecap()?.let { FeaturedRecap(it, opened = it == opened, hidden = it == hidden) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun hideRecapCard(year: Int) = saveSetting { setRecapHiddenYear(year) }

    val missedMentions = c.missedMentions.keys
    /** Every mention as it arrives, for feedback while the chat screen is open. */
    val mentions = c.chat.allMentions
    /** Releases not read yet, shown once after an update. */
    val unreadReleases = c.changelog.unread
    /** Null until read, so the intro does not flash up for somebody who has seen it. */
    val notificationIntroSeen: StateFlow<Boolean?> = c.settings.notificationIntroSeen
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Null until known, like [notificationIntroSeen]. */
    val onboardingSeen: StateFlow<Boolean?> = c.settings.onboardingSeen
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val imageLoader get() = c.imageLoader
    val staticImageLoader get() = c.staticImageLoader
    val posts get() = c.posts

    val activeAccountId: StateFlow<String?> = c.auth.state
        .map { (it as? AuthState.LoggedIn)?.account?.userId }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Whether others may see the active account's 7TV badge and name color, and whether it was asked
     * about that; null while unknown or for a guest. See [me.lesh.chatter.settings.OwnSevenTvStyle].
     */
    val ownSevenTvStyle: StateFlow<OwnSevenTvStyleAnswer?> = combine(activeAccountId, c.settings.ownSevenTvStyle) { userId, style ->
        if (userId == null || style == null) null else OwnSevenTvStyleAnswer(userId, allowed = style.allows(userId), asked = style.asked(userId))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Saves the answer given on a screen that showed [userId]. Dropped if another account has taken
     * over since, up to the moment it is written, so a late tap cannot answer for that one.
     */
    fun chooseOwnSevenTvStyle(userId: String, allow: Boolean) {
        val stillShown = { c.auth.account?.userId == userId }
        if (!stillShown()) return
        saveSetting { chooseOwnSevenTvStyle(userId, allow, stillFor = stillShown) }
    }

    /** Changes to 7TV emotes from their cards and the channel settings, with the 7TV login they need. */
    val sevenTv = SevenTvEdits(c.sevenTvEditing, activeAccountId, c.emotes.version, viewModelScope) { _messages.send(it) }

    internal val channelPages = ChannelPageController(
        scope = viewModelScope,
        activeAccountId = activeAccountId,
        channelAbout = c.channelAbout,
        channelSettings = c.channelSettings,
        sevenTv = sevenTv,
        settings = settings,
        shownIn = c.chat::shownIn,
        previewsAllowed = { !powerSaveMode.value && !saveData.value },
        tell = { _messages.send(it) },
    )

    internal val fieldKeyboard = FieldKeyboard()

    /** By page, the row key of the last message sent from it that its chat still has to go to its newest message for. */
    val sentHere = mutableStateMapOf<String, String>()

    private val composer = Composer(
        scope = viewModelScope,
        outbox = object : Outbox {
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
                // A connection that drops for a moment should not cost the message: it waits, and
                // the send button shows it waiting.
                c.irc.state.awaitConnected(SEND_WAIT_MS)
                return c.chat.send(channel, text, replyTo, sendId, account)
            }

            override fun slowSeconds(channel: String) =
                SendLimits.slowSeconds(roomStates.value[channel], roles.value[channel])

            override suspend fun report(result: SendResult) = reportSendResult(result)
        },
        onInputReplaced = { autocomplete.refresh() },
        onSending = { page, sendId -> if (settings.value.newestAfterSending) sentHere[page] = MessageBuilder.OWN_ID_PREFIX + sendId },
        onSavedDraftDelivered = c.deliveredSends::add,
        deleteStart = fieldKeyboard::deleteStart,
    )

    private suspend fun reportSendResult(result: SendResult) {
        when (result) {
            SendResult.NotConnected -> _messages.send(UiMessage(R.string.error_not_connected))
            SendResult.RateLimited -> _messages.send(UiMessage(R.string.error_rate_limited, tone = PillTone.Warning))
            is SendResult.NicknameInCommand ->
                _messages.send(UiMessage(R.string.error_nickname_in_command, fill = result.logins.joinToString(", "), tone = PillTone.Warning))
            // A command error is shown in the chat.
            SendResult.Ok, SendResult.Empty, SendResult.CommandError -> Unit
        }
    }

    /** The pictures being sent, shared from another app, picked or taken in the input; see [PictureSender]. */
    internal val picture: PictureSender = PictureSender(
        scope = viewModelScope,
        outbox = object : PictureOutbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = try {
                c.imageUploader.upload(picture, target, settings.value.shrinkPictures, onProgress)
            } catch (e: IOException) {
                AppLog.w("Upload", "The upload failed", e)
                throw e
            }

            override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) {
                c.uploadHistory.add(picture, uploaded, target.name)
            }

            override val account: String? get() = c.auth.account?.userId

            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) =
                c.chat.send(channel, text, replyTo, sendId, account)

            override suspend fun report(result: SendResult) = reportSendResult(result)

            override fun discard(picture: Picture) = c.imageUploader.discard(picture)
        },
        stillComing = { pictureInput.awaited },
        onSent = { message ->
            composer.sentPictures(message)
            // A notification tapped while the pictures were on their way asked for its own chat.
            requestedChannel.compareAndSet(null, composer.pageShowing(message.channel))
        },
    )

    /** The editor over the send screen, for one of its pictures. */
    internal val pictureEditing = PictureEditing(viewModelScope, picture, PictureRenderer(c.imageUploader, c.pictureMemory))

    internal val pictureInput: PictureInput = PictureInput(
        scope = viewModelScope,
        files = c.imageUploader,
        open = picture::open,
        openSession = { picture.session.takeIf { picture.isOpen } },
        add = picture::add,
        keep = { pictures, channel, uploader, replyTo ->
            picture.keep(pictures, channel, uploader, replyTo)
            channel?.let { picture.tell(keptIn(it)) }
        },
        room = { picture.room },
        tellOnScreen = picture::tell,
        channels = channels,
        sendChannel = { composer.sendChannel },
        replyTo = { composer.replyTo },
        // A share can start the app, before the settings are read.
        removeInfo = { c.settings.stored().removePictureInfo },
        shrink = { c.settings.stored().shrinkPictures },
        defaultUploader = { uploaderOrDefault(null) },
        tell = { _messages.send(it) },
    )

    val input: TextFieldValue get() = composer.input
    val replyTo: ChatItem? get() = composer.replyTo
    val replyStarts: Int get() = composer.replyStarts
    /** Pages with an unsent draft, marked next to their name. */
    val draftPages: Set<String> get() = composer.draftPages
    val sendChannel: String? get() = composer.sendChannel
    /** See [Composer.lostChannel]. */
    val lostChannel: String? get() = composer.lostChannel
    val sendWait: SlowWait? get() = composer.sendWait
    val sendingShown: Boolean get() = composer.sendingShown
    val draftShown: Int get() = composer.draftShown
    val tuckedHint: String? get() = composer.tuckedHint

    /**
     * Tucks [command]'s hint in the draft [forDraft] counted as shown, or brings it back with null;
     * a draft swapped out meanwhile is left as it is.
     */
    fun tuckHint(command: String?, forDraft: Int) {
        if (forDraft == composer.draftShown) composer.tuckedHint = command
    }

    internal val pickerEmotes = c.pickerEmotes()

    internal val autocomplete: InputSuggestions = InputSuggestions(
        scope = viewModelScope,
        composer = composer,
        picture = picture,
        words = WordSuggestions(
            settings = settings,
            emotesFor = pickerEmotes.listed::forChannel,
            namesIn = { channel -> channel?.let { c.chat.chatters(it) }.orEmpty() },
            emoji = pickerEmotes.emoji,
            rememberEmote = { name -> saveSetting { addRecentEmote(name) } },
        ),
        chattersIn = c.chat::people,
        nicknames = { c.nicknames.nicknames.value },
        botCommands = c.botCommands,
        twitchCommands = c.twitchCommands,
        roleIn = ::roleIn,
    )

    /** What the user does to a person from their card or in the settings. */
    internal val person = c.personActions(viewModelScope, ::tell, offerUndo = { offerUndo(BlockOffer(it, c.blocked.list)) })

    /**
     * The page the pager should scroll to: one requested from outside (a notification tap), or one
     * just added or combined.
     */
    val requestedChannel = MutableStateFlow<String?>(null)

    /**
     * True until the settings and the inbox have closed for a chat asked for from outside. Not part
     * of [requestedChannel]: adding a channel in the settings sets that too and closes nothing.
     */
    val uncoveringChat = MutableStateFlow(false)

    /** Closes what covers the chat, for a notification or shortcut that asks for [page]. */
    fun uncoverChat(page: String?) {
        closeRecap()
        // A message already on its way goes out first; the chat asked for opens after it.
        val kept = picture.makeWay(pictureEditing.isUnsaved)
        uncoveringChat.value = true
        val waitsIn = kept?.channel ?: return
        // There the chat shows it.
        if (page != null && waitsIn in channelsOf(page)) return
        viewModelScope.launch {
            delay(SCREEN_CHANGE_MS)
            tell(keptIn(waitsIn))
        }
    }

    private fun keptIn(channel: String) = UiMessage(R.string.picture_kept, channelInfo.value[channel]?.displayName ?: channel, PillTone.Info)

    /** Goes on with a message the chat offers again; see [PictureSender.kept]. */
    internal fun goOnWithPictures(message: KeptPictures) = picture.goOn(message, ::uploaderOrDefault)

    /**
     * The message a mention notification or the inbox points at. Cleared by its chat once it
     * scrolled there or found the message gone.
     */
    val requestedMessage = MutableStateFlow<MessageJump?>(null)

    /** Opens [channel] scrolled to the message [id]. */
    fun openMessage(channel: String, id: String) {
        requestedMessage.value = MessageJump(channel, id)
        requestedChannel.value = channel
    }

    /** The search of the chat, opened from the input's menu. */
    internal val chatSearch = ChatSearchController(::openMessage)

    /** What the user does to the channel list, from the chat or the settings. */
    internal val channelActions = ChannelActions(
        scope = viewModelScope,
        channels = c.channels,
        account = { c.auth.account },
        mayHaveNotifiedLive = c.liveAlerts::mayHaveNotified,
        open = { requestedChannel.value = it },
        endSearch = chatSearch::endFor,
        offerUndo = ::offerUndo,
        tell = ::tell,
    )

    /** The raid to offer in [channel]'s chat; see [me.lesh.chatter.chat.Raids]. */
    fun raidOfferedIn(channel: String): Flow<Raid?> = c.chat.raids.offeredIn(channel)

    fun goAlong(raid: Raid) = channelActions.goAlong(raid, onWent = { c.chat.raids.settle(raid) })

    fun closeRaidOffer(raid: Raid) = c.chat.raids.settle(raid)

    internal val followedChannelOffers by lazy {
        FollowedChannelOffers(
            c.auth.state,
            c.channels.savedChannels,
            apiFor = { userId -> c.helix.onlyWhile { c.auth.account?.userId == userId } },
            channelActions::removedPages,
        )
    }

    /** What [search] finds on [pages] right now; see [me.lesh.chatter.chat.MessageBuffers.search]. */
    suspend fun searchChat(pages: List<String>, search: ChatSearch, nicknames: Map<String, String>): List<SearchHit> =
        c.chat.search(pages, search, nicknames)

    internal val inbox = InboxNavigation()

    /** Whispers not sent yet; the inbox's own view model is gone whenever another screen covers it. */
    internal val whisperDrafts = WhisperDrafts()

    internal val formDrafts = FormDrafts(account = { c.auth.account?.userId }, tellKept = {
        viewModelScope.launch {
            delay(SCREEN_CHANGE_MS)
            tell(UiMessage(R.string.form_entry_kept, tone = PillTone.Info))
        }
    })

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    /** One-off feedback for the snackbar. */
    val messages = _messages.receiveAsFlow()

    /**
     * Shows [message] in the pill of whichever screen is open. The other view models get this too:
     * what they started may only fail once their own screen is closed.
     */
    internal suspend fun tell(message: UiMessage) = _messages.send(message)

    /** Says that a list takes no more when what was just added found no [room] in it. */
    private suspend fun tellIfFull(room: Boolean) {
        if (!room) tell(UiMessage(R.string.list_full))
    }

    /** Writes a setting off the main thread; the screen follows through [settings]. */
    private fun saveSetting(write: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { c.settings.write() }
    }

    // Only the latest; an undo for something done earlier is not worth showing any more.
    private val _undoOffers = Channel<UndoOffer>(Channel.CONFLATED)
    /** What was just done and may be taken back, each offered once. */
    val undoOffers = _undoOffers.receiveAsFlow()

    private suspend fun offerUndo(offer: UndoOffer) = _undoOffers.send(offer)

    /** Channels whose recent messages just failed to load; the pill says so for a moment. */
    private val historyFailed = MutableStateFlow<Set<String>>(emptySet())

    private val _unreachable = MutableStateFlow<List<String>>(emptyList())
    /** Outside services that just did not answer, by display name; the pill names them for a moment. */
    val unreachable: StateFlow<List<String>> = _unreachable

    init {
        // A bubble stays open when the app is closed.
        c.chat.windows.watchUnfinished(this) { !inBubble && (composer.hasUnsent || picture.isOpen || picture.kept.isNotEmpty() || !whisperDrafts.isEmpty || !formDrafts.isEmpty) }
        // Each new one keeps the pill up a little longer, so an outage of several shows them together.
        viewModelScope.launch {
            c.trouble.unreachable.collectLatest { service ->
                _unreachable.update { if (service in it) it else it + service }
                delay(NOTICE_SHOWN_MS)
                _unreachable.value = emptyList()
            }
        }
        viewModelScope.launch {
            c.chat.historyFailed.collectLatest { channel ->
                historyFailed.update { it + channel }
                delay(NOTICE_SHOWN_MS)
                historyFailed.value = emptySet()
            }
        }
        // Loading again makes the failure old news, also when it works within the warning's time.
        viewModelScope.launch {
            c.chat.historyLoading.collect { loading -> historyFailed.update { it - loading } }
        }
        viewModelScope.launch { c.chat.refused.collect(composer::onRefused) }
        viewModelScope.launch { dropUnopenable(requestedChannel, requestedMessage, c.channels, ::tell) }
        // The settings and the chat would otherwise look as if nothing had happened.
        viewModelScope.launch {
            c.auth.loggedInBeside.collect { active ->
                if (inBubble && !c.chat.windows.isVisible(this@MainViewModel)) return@collect
                tell(UiMessage(R.string.login_beside, active.name, PillTone.Success))
            }
        }
        viewModelScope.launch {
            c.scheduledFailures.collect {
                // Not on screen, a bubble would only say it when opened again; another window or a notification already did.
                if (inBubble && !c.chat.windows.isVisible(this@MainViewModel)) return@collect
                _messages.send(UiMessage(R.string.error_scheduled_failed, it.channel))
            }
        }

        // Android may end the process while Chatter is in the background; the drafts come back
        // with the window.
        savedState.get<Bundle>(DRAFTS_KEY)?.run {
            getString(CHAT_DRAFTS_KEY)?.let(composer::restore)
            getString(PICTURE_KEY)?.let { picture.restore(it, ::uploaderOrDefault) }
            getString(KEPT_PICTURES_KEY)?.let(picture::restoreKept)
            getString(WHISPER_DRAFTS_KEY)?.let(whisperDrafts::restore)
            getString(CONVERSATION_KEY)?.let(inbox::restore)
        }
        savedState.setSavedStateProvider(DRAFTS_KEY, ::saveDrafts)
        viewModelScope.launch { pages.collect(formDrafts::keepPages) }
        viewModelScope.launch {
            c.auth.state.filter { it != AuthState.Loading }.map { (it as? AuthState.LoggedIn)?.account?.userId }.distinctUntilChanged().drop(1).collect {
                // An answer given there was meant to come from the account before.
                openUnbanRequests.value = null
            }
        }
        // After Android ended the app a bubble can be back first, and cannot tell which pictures the main window restores.
        if (!inBubble) {
            val restored = picture.pictures + picture.kept.flatMap { it.pictures }
            viewModelScope.launch { c.imageUploader.discardUnused(restored.map { it.picture }) }
        }
        viewModelScope.launch { c.channels.savedChannels.filterNotNull().collect(picture::keepChannels) }
        viewModelScope.launch {
            composer.dropDelivered(c.deliveredSends::all)
            combine(c.auth.state, c.auth.knownUserIds, ::Pair).collect { (state, known) ->
                if (state == AuthState.Loading) return@collect
                val active = (state as? AuthState.LoggedIn)?.account?.userId
                val shownBefore = composer.draftShown
                composer.useAccount(active, known.toSet())
                picture.keepAccounts(known)
                whisperDrafts.keepAccounts(known)
                formDrafts.keepAccounts(known)
                inbox.useAccount(active)
                // As on a page change: what was suggested belongs to the other account's draft.
                autocomplete.refresh(reset = composer.draftShown != shownBefore)
                takeBubbleDrafts()
            }
        }
        if (inBubble) c.bubbleDrafts.opened(composer) else viewModelScope.launch { c.bubbleDrafts.left.collect { takeBubbleDrafts() } }
    }

    /** What covers the rest of the window comes first, so a huge text behind it cannot take its room. */
    private fun saveDrafts(): Bundle {
        val room = SavedRoom()
        val saved = Bundle()
        saved.putString(PICTURE_KEY, picture.save(pictureEditing.isUnsaved, room))
        val conversationOpen = inbox.whisperTarget.value != null
        if (conversationOpen) saved.putString(WHISPER_DRAFTS_KEY, whisperDrafts.save(room))
        saved.putString(CHAT_DRAFTS_KEY, composer.save(room))
        if (!conversationOpen) saved.putString(WHISPER_DRAFTS_KEY, whisperDrafts.save(room))
        saved.putString(KEPT_PICTURES_KEY, picture.saveKept(room))
        saved.putString(CONVERSATION_KEY, inbox.save())
        return saved
    }

    /**
     * The page this window shows: a channel or a combined chat key. Differs from [activePage] while
     * a bubble is open; that one belongs to the chat screen.
     */
    val shownPage: String? get() = composer.shownPage

    /** The newest message each page had on screen; see [onSeen]. */
    private val seen = HashMap<String, ReadMark>()

    /**
     * How far each page had been read when the user last left it. Fixed until they leave again, so
     * the line stays put while they catch up.
     */
    private val readMarks = mutableStateMapOf<String, ReadMark>()

    /** [mark] is now the newest message on screen for [page]. */
    fun onSeen(page: String, mark: ReadMark) {
        seen[page] = mark
    }

    /** Where the unread line of [page] goes; null for a page never left. */
    fun readMark(page: String): ReadMark? = readMarks[page]

    /** Kept here, as the chat is built anew when the phone turns or the settings close. */
    private val foundLines = HashMap<String, ReadMark>()

    fun lineFoundFor(page: String): ReadMark? = foundLines[page]

    /** The user has been at the unread line of [page] that [mark] set, or went on to the newest message. */
    fun onLineFound(page: String, mark: ReadMark) {
        foundLines[page] = mark
    }

    /** The user is leaving [page], for another page or app. */
    private fun leave(page: String) {
        seen[page]?.let { readMarks[page] = it }
    }

    /**
     * The history filled a gap after a reconnect: the page on screen gets its unread line above
     * what was missed, unless an older line already covers it.
     */
    private fun markGap(gap: GapFilled) {
        val page = shownPage ?: return
        val showsChannel = page == gap.channel || c.channels.groups.value[page]?.channels?.contains(gap.channel) == true
        if (!showsChannel) return
        if ((readMarks[page]?.timestamp ?: Long.MAX_VALUE) < gap.oldest) return
        readMarks[page] = ReadMark(id = "", timestamp = gap.oldest - 1)
    }

    val readingPlaces = ReadingPlaces()

    init {
        // After a logout the chats start empty.
        viewModelScope.launch {
            combine(c.auth.state, c.channels.pages) { state, pages -> if (state == AuthState.LoggedOut) emptyList() else pages }
                .collect(readingPlaces::limitTo)
        }
    }

    val chatStatuses = ChatStatuses(c.chat.connectionStatus, c.chat.historyLoading, historyFailed, groups)
    val emptyChatReasons =
        EmptyChatReasons(c.chat.connectionStatus, c.chat.confirmedJoins, c.chat.historyLoading, c.chat.historyAnswered, settings, groups)

    init {
        viewModelScope.launch { c.chat.gapsFilled.collect(::markGap) }
    }

    /** The messages of a channel, or of a combined chat by its key. */
    fun chat(page: String) = c.chat.messages(page)

    /** The open catch-up summary; null while none is. */
    var catchUp by mutableStateOf<CatchUpSummary?>(null)
        private set
    private var catchUpJob: Job? = null

    /**
     * Has Gemini Nano sum up [missed], the messages of [page] that arrived while away. Whispers are
     * left out: they are not what happened in the channel.
     */
    fun summarize(page: String, missed: List<ChatItem>) {
        catchUpJob?.cancel()
        val fromChannel = missed.filter { it.whisper == null }
        val info = c.channels.info.value
        val name = c.channels.groups.value[page]?.displayName(info) ?: info[page]?.displayName ?: page
        catchUp = CatchUpSummary(name, fromChannel.size)
        catchUpJob = viewModelScope.launch {
            try {
                c.onDeviceModel.summarize(
                    channel = name,
                    missed = fromChannel,
                    combined = ChannelGroup.isKey(page),
                    language = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH),
                    ownLogin = c.auth.account?.login,
                ).collect { catchUp = catchUp?.copy(text = it.text, leftOut = it.leftOut) }
                catchUp = catchUp?.copy(done = true)
            } catch (e: ModelFailure) {
                catchUp = catchUp?.copy(done = true, trouble = e.trouble)
            }
        }
    }

    fun closeCatchUp() {
        catchUpJob?.cancel()
        catchUp = null
    }

    /** The channels a page reads from. */
    private fun channelsOf(page: String): List<String> =
        if (ChannelGroup.isKey(page)) groups.value[page]?.channels.orEmpty() else listOf(page)

    /**
     * Moves this window to [page]. Selecting the current page again reloads a combined chat whose
     * channels changed.
     */
    fun selectChannel(page: String?) {
        val channels = page?.let(::channelsOf).orEmpty()
        val left = shownPage
        if (!composer.show(page, channels)) return
        AppLog.d("Screen", if (channels.isEmpty()) "No channel open" else "Opened ${channels.joinToString { AppLog.channel(it) }}${if (inBubble) " in a bubble" else ""}")
        if (left != page) left?.let(::leave)
        c.chat.windows.setChannels(this, channels.toSet())
        // The chat screen follows this; a bubble must not move it.
        if (!inBubble) c.chat.activePage.value = page
        // Behind a cover nothing is seen; [setChatCovered] makes up for it.
        if (!chatCovered) channels.forEach {
            clearNotification(it)
            c.chat.clearUnread(it)
            readMentionsOf(it)
        }
        // Remembered for after a restart: the chat screen's page, not a bubble's channel.
        if (page != null && !inBubble) rememberLastChannel(page)
        takeBubbleDrafts()
        // A suggestion still on its way belongs to the page that was left; the draft that came
        // back gets its own, so a command's hint is there again.
        autocomplete.refresh(reset = true)
    }

    /** Writes in [channel] from now on; it must be one of the page's channels. */
    fun selectSendChannel(channel: String) {
        composer.selectSendChannel(channel)
        autocomplete.refresh()
    }

    /**
     * The last channel is written after swiping settles. Each write rewrites the file and reparses
     * every flow on that store, too much for channels the user only passes through.
     */
    private var pendingLastChannel: String? = null
    private var lastChannelJob: Job? = null

    private fun rememberLastChannel(channel: String) {
        pendingLastChannel = channel
        lastChannelJob?.cancel()
        lastChannelJob = viewModelScope.launch {
            delay(LAST_CHANNEL_DELAY_MS)
            writeLastChannel()
        }
    }

    private fun writeLastChannel() {
        val channel = pendingLastChannel ?: return
        pendingLastChannel = null
        lastChannelJob?.cancel()
        viewModelScope.launch { c.channels.setLastChannel(channel) }
    }

    fun setUiVisible(visible: Boolean) {
        c.chat.windows.setVisible(this, visible, composer.shownChannels.toSet(), inBubble)
        // Leaving may come before the delay ends; then this is the last chance to write it.
        if (!visible) {
            writeLastChannel()
            shownPage?.let(::leave)
        }
        if (visible) {
            c.connect()
            if (!chatCovered) clearShownUnread()
        }
    }

    private val chatCovers = HashSet<ChatCover>()

    /** Whether something lies over the chat, see [ChatCover]; what arrives behind it was not seen. */
    var chatCovered by mutableStateOf(false)
        private set

    fun setChatCovered(by: ChatCover, covers: Boolean) {
        if (covers) chatCovers += by else chatCovers -= by
        val covered = chatCovers.isNotEmpty()
        if (covered == chatCovered) return
        chatCovered = covered
        c.chat.windows.setCovered(this, covered)
        if (covered) return
        clearShownUnread()
        readShownChannels()
    }

    private fun clearShownUnread() {
        composer.shownChannels.forEach {
            c.chat.clearUnread(it)
            clearNotification(it)
        }
        takeBubbleDrafts()
    }

    /**
     * Closes the bubble of [channel] as well, and its text moves to the input here. While something
     * else is written there, the bubble stays and keeps it.
     */
    private fun clearNotification(channel: String) {
        if (inBubble) return
        val page = composer.pageShowing(channel)
        if (!c.bubbleDrafts.writersIn(channel).all { composer.hasRoom(it, page) }) return
        c.notifier.clear(channel, unlessBubble = !c.bubbleDrafts.isOpen(channel))
    }

    private fun takeBubbleDrafts() {
        if (!inBubble) c.bubbleDrafts.take { composer.takeOver(it.account, composer.pageShowing(it.channel), it.draft) }
    }

    /** The bubble of this window closes; [forGood] unless Android opens it again with what it saved. */
    fun bubbleClosed(forGood: Boolean) = c.bubbleDrafts.closed(composer, forGood)

    /** The window is gone; it reads nothing any more. */
    override fun onCleared() {
        c.chat.windows.setVisible(this, visible = false, channels = emptySet())
        c.chat.windows.setCovered(this, false)
        c.chat.windows.forgetUnfinished(this)
        super.onCleared()
    }

    /**
     * The account's role in [channel], for the commands it can run there. Its own channel counts
     * before Twitch says so.
     */
    private fun roleIn(channel: String): ChatRole =
        if (channel.equals(ownLogin, ignoreCase = true)) ChatRole.Broadcaster else roles.value[channel] ?: ChatRole.Viewer

    /**
     * Mentions the author of [item], in the channel it was written in on a combined chat. False if
     * there is no name or no input to put it in, as for a guest.
     */
    fun mention(item: ChatItem): Boolean {
        if (c.auth.account == null || settings.value.readOnly) return false
        val name = item.displayName ?: item.login ?: return false
        mentionName(item.channel, ChatterList.Entry(item.login ?: name, name))
        return true
    }

    /** The user's last three messages where the input sends to, newest first. From memory. */
    suspend fun recentlySent(): List<String> {
        val channel = sendChannel ?: return emptyList()
        return c.chat.recentlySent(channel, limit = 3)
    }

    /** Puts [text] into the input to send it again, with the cursor at its end. */
    fun reuseSent(text: String) {
        composer.input = TextFieldValue(text, TextRange(text.length))
        autocomplete.refresh()
    }

    /** Asks Twitch to switch the chat modes where the input sends to. */
    fun changeChatModes(modes: RoomState) {
        sendChannel?.let { c.chat.changeChatModes(it, modes) }
    }

    /** Loads the delay for non-mods where the input sends to, which only Twitch's API tells. */
    fun loadNonModDelay() {
        sendChannel?.let(c.chat::loadNonModDelay)
    }

    /** What the author of [item] said in its channel lately, oldest first. From memory. */
    suspend fun recentMessagesOf(item: ChatItem): List<ChatItem> {
        val login = item.login ?: return emptyList()
        return c.chat.messagesFrom(item.channel, login)
    }

    /** Twitch badge image for the user's role in a channel (moderator sword etc.). */
    fun roleBadge(channel: String, role: ChatRole): Badge? =
        role.badgeTag?.let { c.badges.resolve(c.chat.rooms.id(channel), it, userId = null).firstOrNull() }

    // Inbox

    /** Reads the mentions of the channels on screen, as opening them does. */
    fun readShownChannels() {
        // A back gesture held halfway shows a bit of the chat, and can still be called off.
        if (!chatCovered) composer.shownChannels.forEach(::readMentionsOf)
    }

    /** Opening a chat reads its mentions in the inbox; the button in the chat keeps those not on screen. */
    private fun readMentionsOf(channel: String) {
        viewModelScope.launch {
            val unread = c.inbox.markChannelRead(channel)
            c.missedMentions.add(unread.map { it.mentionKey }, account = unread.firstOrNull()?.owner)
        }
    }

    /** Mentions currently on screen; one on screen is read, however it came to be unread. */
    fun onMentionsSeen(ids: Set<String>) {
        c.missedMentions.onSeen(ids)
        // Called on every scroll that changes visible mentions, almost always read ones; only
        // unread ones are worth a write.
        if (c.inbox.mentions.value.none { !it.read && it.isAmong(ids) }) return
        viewModelScope.launch { c.inbox.markRead(ids) }
    }

    // Hidden and saved from the chat

    /** Shows [emote] as its name from now on: in [channel] only, or everywhere for null. */
    fun hideEmote(emote: Emote, channel: String?) {
        viewModelScope.launch { tellIfFull(c.hiddenEmotes.hide(emote, channel)) }
    }

    /** Leaves every badge of [badge]'s kind out, in every channel. */
    fun hideBadge(badge: Badge) {
        viewModelScope.launch { tellIfFull(c.hiddenBadges.hide(badge)) }
    }

    /** Shows the kind of badge [kind] names again; see [Badge.kind]. */
    fun showBadge(kind: String) {
        viewModelScope.launch { c.hiddenBadges.show(kind) }
    }

    /** Keeps [item] under Inbox → Saved and says so in the chat. */
    fun saveMessage(item: ChatItem) {
        viewModelScope.launch {
            tell(
                if (c.saved.save(SavedMessage.of(item))) UiMessage(R.string.saved_message_done, tone = PillTone.Success)
                else UiMessage(R.string.saved_messages_full),
            )
        }
    }

    fun unsaveMessage(id: String) {
        viewModelScope.launch { c.saved.remove(id) }
    }

    // Writing

    /**
     * Answers [item] with the next message. False if it cannot be answered, see [canAnswer] and
     * [Composer.startReply], and for a guest or while the input is hidden.
     */
    fun startReply(item: ChatItem): Boolean {
        if (c.auth.account == null || settings.value.readOnly) return false
        if (!settings.value.deletedMessages.canAnswer(item)) return false
        if (!composer.startReply(item)) return false
        autocomplete.refresh()
        return true
    }

    fun cancelReply() = composer.cancelReply()

    /** Before the conversation of [item] shows, whose input answers it. */
    fun openConversation(item: ChatItem) {
        composer.openConversation()
        startReply(item)
    }

    fun closeConversation() {
        composer.closeConversation()
        // A combined chat may be back on another channel, with other emotes.
        autocomplete.refresh()
    }

    fun leaveConversation() = composer.leaveConversation()

    /** Cancels the reply on the send screen and in the chat's input, which it came from. */
    fun cancelPictureReply() {
        picture.replyTo?.let(composer::dropReply)
        picture.cancelReply()
    }

    /** Changes with every follow and every reply in a followed thread; read through [isFollowingThread]. */
    val followedThreads = c.chat.threads.followed

    fun isFollowingThread(threadId: String) = c.chat.threads.isFollowing(threadId)

    fun followThread(threadId: String, follow: Boolean) =
        if (follow) c.chat.threads.follow(threadId) else c.chat.threads.unfollow(threadId)

    fun send() {
        autocomplete.finishInput()
        composer.send()
    }

    /** Messages the active account planned to send later, soonest first. */
    val scheduled: StateFlow<List<ScheduledMessage>> = combine(c.scheduled.messages, c.auth.state) { all, state ->
        val account = (state as? AuthState.LoggedIn)?.account?.userId
        all.filter { it.account == account }.sortedBy { it.sendAt }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Those of [scheduled] that failed in a channel removed since. */
    val scheduledLeftBehind: StateFlow<List<ScheduledMessage>> = combine(scheduled, c.channels.savedChannels) { messages, channels ->
        messages.leftBehind(channels)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val plannedTime: PlannedTime? get() = composer.plannedTime

    /** Writes the input for later, at [time]; null sends it right away again. */
    fun planInput(time: PlannedTime?) {
        composer.plannedTime = time
    }

    /**
     * Plans the input for [plannedTime], where it would go now. False when that time has passed
     * meanwhile: the message would go out at once, so another time has to be picked.
     */
    fun sendPlanned(): Boolean {
        val time = composer.plannedTime ?: return false
        val now = System.currentTimeMillis()
        val sendAt = time.sendAt(now)
        if (sendAt <= now) return false
        val channel = sendChannel ?: return true
        val account = c.auth.account?.userId ?: return true
        autocomplete.finishInput()
        composer.takeOutSent()
        val text = composer.input.text.trim()
        if (text.isEmpty()) return true
        val replyTo = composer.replyTo
        c.scope.launch { c.scheduled.add(account, channel, text, replyTo, sendAt) }
        composer.clearInput()
        composer.cancelReply()
        composer.plannedTime = null
        autocomplete.refresh()
        return true
    }

    /** Puts a planned message back into the input to change it; only into an empty one, so nothing typed is lost. */
    fun takeBackScheduled(message: ScheduledMessage) {
        if (composer.input.text.isNotBlank()) return
        val shown = composer.draftShown
        viewModelScope.launch {
            val taken = c.scheduled.take(message.id) ?: return@launch
            // Something else was typed, taken back or brought on screen while the list was saved.
            if (composer.input.text.isNotBlank() || composer.draftShown != shown) return@launch c.scheduled.putBack(taken)
            composer.selectSendChannel(taken.channel)
            composer.input = TextFieldValue(taken.text, TextRange(taken.text.length))
            // Back with its time, so sending it again keeps it planned; a failed one goes out now. A
            // time that passed meanwhile makes Send ask for another instead of sending at once.
            composer.plannedTime = PlannedTime.At(taken.sendAt).takeUnless { taken.failed }
            // The reply the input had would otherwise carry over to a message that had none.
            composer.cancelReply()
            taken.reply?.toItem()?.let(composer::startReply)
            autocomplete.refresh()
        }
    }

    fun dropScheduled(message: ScheduledMessage) {
        c.scope.launch { c.scheduled.take(message.id) }
    }

    internal val crashOffer = CrashOffer(viewModelScope, c.crashLog, c.earlierExitsRead)

    // Login

    /** A login handed over by the Chatter website, waiting for the user's yes. */
    internal val linkedLogin = LinkedLoginOffer(
        scope = viewModelScope,
        lastingScope = c.scope,
        ownerOf = c.auth::ownerOf,
        logIn = c.auth::addLinkedToken,
        revoke = c.auth::discardLinkedToken,
    )

    /** From guest mode back to the login screen. */
    fun leaveGuest() {
        viewModelScope.launch { c.auth.leaveGuest() }
    }

    /** Profiling builds' way past the login: reads [channel] as a guest. */
    fun readAsGuest(channel: String) {
        viewModelScope.launch {
            // The profile journeys need the chat right away, even on a fresh install.
            c.settings.setOnboardingSeen(true)
            if (c.auth.account == null) c.auth.continueAsGuest()
            channelActions.add(channel)
        }
    }

    /** Opens the login for [userId], whose login is about to end, or for anyone when null. */
    fun logInAgain(userId: String? = null) {
        requestedLogin.value = RequestedLogin(userId)
    }

    /** Opens the login for an account whose login ended; one that was in use then is again after it. */
    fun logInEnded(ended: EndedLogin) {
        requestedLogin.value = RequestedLogin(returning = ended.userId.takeIf { ended.wasActive })
    }

    fun markEndedSeen(userId: String) {
        viewModelScope.launch { c.auth.markEndedSeen(userId) }
    }

    fun markEndingSeen(userId: String) {
        viewModelScope.launch { c.auth.markEndingSeen(userId) }
    }

    fun undo(offer: UndoOffer) = when (offer) {
        is Removal -> channelActions.undo(offer)
        is ModerationOffer -> moderation.undo(offer.undo)
        is BlockOffer -> person.undo(offer.block)
    }

    /** Reads the battery settings again, e.g. after the user changed them. */
    fun refreshBatteryRestrictions() = c.backgroundHealth.refresh()

    fun dismissBackgroundStop() = c.backgroundHealth.dismiss()

    /** The sites pictures can be sent to. */
    val uploaderSetup: StateFlow<UploaderSetup> = c.uploaders.setup

    /** The site [id], or the one from the settings; waits until both are read after a start. */
    internal suspend fun uploaderOrDefault(id: String?): UploadTarget? =
        c.uploaders.stored().targetOrDefault(id, c.settings.stored().uploader)

    /** Null until the channel list was read, so an empty one means no channel is open. */
    val savedChannels = c.channels.savedChannels

    /** A settings page to open over the current screen, cleared by the settings once open. */
    internal val requestedSettingsPage = MutableStateFlow<SettingsSubPage?>(null)

    /** The login to open over the settings, which clear it. */
    internal val requestedLogin = MutableStateFlow<RequestedLogin?>(null)

    /** Twitch's login page or the token login covers the settings; a sheet over it would get in the way of logging in. */
    internal val loginPageOpen = MutableStateFlow(false)

    /** The screen a debug link asked for; AppRoot clears it, or the settings for one of theirs. */
    internal val requestedDevLink = MutableStateFlow<DevLink?>(null)

    fun openUploaderSettings() {
        requestedSettingsPage.value = SettingsSubPage.ImageUploader
    }

    /** The update notes were seen and should not come back. */
    fun markChangelogRead() = c.changelog.markRead()

    fun markNotificationIntroSeen() = saveSetting { setNotificationIntroSeen() }

    fun finishOnboarding() = saveSetting { setOnboardingSeen(true) }

    /** A newer GitHub release, for the GitHub APK; null otherwise. */
    val availableUpdate = c.updates.available

    /** An update on Google Play, for the Play build; null otherwise. */
    val playUpdate = c.playUpdates.available

    fun checkForUpdate() = c.checkForUpdate()

    fun hidePlayUpdateInChat() = c.playUpdates.hideInChat()

    private companion object {
        /** How long a channel must stay on screen to be remembered as the last one. */
        const val LAST_CHANNEL_DELAY_MS = 1_500L

        /** How long the pill shows a warning. */
        const val NOTICE_SHOWN_MS = 4_000L

        /** Until the screen before has slid away, as it still takes messages itself until then. */
        const val SCREEN_CHANGE_MS = 700L

        /** Where the drafts are kept when Android saves the window. */
        const val DRAFTS_KEY = "drafts"
        const val CHAT_DRAFTS_KEY = "chatDrafts"
        const val PICTURE_KEY = "picture"
        const val KEPT_PICTURES_KEY = "keptPictures"
        const val WHISPER_DRAFTS_KEY = "whisperDrafts"
        const val CONVERSATION_KEY = "conversation"

        /**
         * How long a message sent while the chat reconnects waits for it. Long enough for a network
         * change; a message much later than that may no longer fit the chat.
         */
        const val SEND_WAIT_MS = 15_000L
    }
}

/** The year in [MainViewModel.featuredRecap]: confetti on the gear until [opened] or [hidden], a card atop the settings until [hidden]. */
data class FeaturedRecap(val year: Int, val opened: Boolean, val hidden: Boolean)

/** The active account's answer about its own 7TV style; see [MainViewModel.ownSevenTvStyle]. */
data class OwnSevenTvStyleAnswer(val userId: String, val allowed: Boolean, val asked: Boolean)

/**
 * Twitch's login page, to log the account with the user id [again] in once more, or for anyone when
 * null. [returning]: see [me.lesh.chatter.auth.TwitchLoginPage.returning].
 */
internal data class RequestedLogin(val again: String? = null, val returning: String? = null)
