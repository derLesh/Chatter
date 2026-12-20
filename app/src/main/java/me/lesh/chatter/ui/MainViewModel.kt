package me.lesh.chatter.ui

import android.os.Bundle
import java.io.IOException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.AppContainer
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.RecentUpload
import me.lesh.chatter.upload.CustomUploader
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import java.util.UUID
import me.lesh.chatter.ai.ModelFailure
import me.lesh.chatter.ai.ModelTrouble
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.TokenOwner
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.RemovedPage
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.chat.ChatSearch
import me.lesh.chatter.chat.QuickFilter
import me.lesh.chatter.chat.SearchHit
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.chat.ChatCommand
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.ChatStatus
import me.lesh.chatter.chat.GapFilled
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.ModerationUndo
import me.lesh.chatter.chat.PinnedMessage
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.SlowWait
import me.lesh.chatter.irc.awaitConnected
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.crash.Crash
import me.lesh.chatter.crash.DeviceInfo
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteOwner
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.ui.chat.PlannedTime
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.EmoteSize
import me.lesh.chatter.settings.LineSpacing
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.PostCardSettings
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.settings.CheckedBackup
import me.lesh.chatter.settings.RestoreState
import me.lesh.chatter.settings.SettingsBackup
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.settings.TapAction
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.settings.NameStyle
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.stats.YearStats
import me.lesh.chatter.ui.chat.ReadMark
import me.lesh.chatter.ui.chat.canAnswer
import me.lesh.chatter.ui.inbox.WhisperTarget
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.util.AppIcon
import me.lesh.chatter.util.Autocomplete
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import me.lesh.chatter.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import me.lesh.chatter.util.shownVersion
import me.lesh.chatter.ui.channels.ChannelPageController
import me.lesh.chatter.ui.pill.PillTone

/**
 * A message for the pill: a string resource and its argument, [fill], which stands out in it.
 * Resolved on screen, so a message that is up follows a language change.
 */
data class UiMessage(val text: Int, val fill: String? = null, val tone: PillTone = PillTone.Error)

/** A message to scroll to: [id] in [channel]'s chat. */
data class MessageJump(val channel: String, val id: String)

/**
 * A search of the chat [page], or of every page with [allChannels]: what was typed, narrowed by the
 * chips and by a chatter picked from the results. While not [shown] the user is looking at a
 * message it found, and a hint over the chat leads back. [key] tells one search from the next,
 * also after the app was closed in the background, so a new one starts empty and at the top.
 */
data class ChatSearchSession(
    val page: String,
    val key: String = UUID.randomUUID().toString(),
    val query: String = "",
    val allChannels: Boolean = false,
    val quickFilters: Set<QuickFilter> = emptySet(),
    val from: SearchedChatter? = null,
    val shown: Boolean = true,
)

/** A chatter the search is narrowed to: [login] to match, [name] to show on its chip. */
data class SearchedChatter(val login: String, val name: String)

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
sealed interface UndoOffer

/** A just removed channel or combined chat, with the name it was shown under. */
class Removal(val name: String, val removed: RemovedPage) : UndoOffer

/** A ban or timeout given from the user card. */
class ModerationOffer(val undo: ModerationUndo) : UndoOffer

class MainViewModel(private val c: AppContainer, savedState: SavedStateHandle) : ViewModel() {
    val authState = c.auth.state

    /**
     * Whether the last login ended without the user logging out, so the login screen can say why.
     */
    val sessionExpired = c.auth.sessionExpired

    /** The user's Twitch id, for the supporter claim; GitHub Sponsors does not know it. */
    val ownTwitchId: String? get() = c.auth.account?.userId
    val ownLogin: String get() = c.auth.account?.login.orEmpty()
    val ownDisplayName: String get() = c.auth.account?.let { it.displayName.ifEmpty { it.login } }.orEmpty()

    /** All logged-in accounts, for the account switcher. */
    val accounts = c.auth.accounts
    /** Accounts whose login ended on its own; they can be logged in again or removed. */
    val endedLogins = c.auth.ended
    val channels = c.channels.channels
    /** Channels and combined chats in pager order. */
    val pages = c.channels.pages
    /** Combined chats by their key in [pages]. */
    val groups = c.channels.groups
    val channelInfo = c.channels.info
    val customNames = c.channels.customNames
    val mutedChannels = c.channels.mutedChannels
    val hiddenUnread = c.channels.hiddenUnread
    val lastChannel = c.channels.lastChannel
    val unreadMentions = c.chat.unreadMentions
    val unreadMessages = c.chat.unreadMessages
    val channelsWithNews = c.chat.channelsWithNews
    val settings = c.settings.settings
    val recentEmotes = c.settings.recentEmotes
    val connection = c.irc.state
    val activePage = c.chat.activePage
    val modChannels = c.chat.rooms.moderated
    val powerSaveMode = c.powerSaveMode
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

    /** Lets the message AutoMod holds in [item] into the chat, or denies it. */
    fun resolveHeld(item: ChatItem, allow: Boolean) {
        c.chat.resolveHeld(item, allow)
    }

    /** Monitored and restricted chatters where the user moderates, per channel by lowercase login. */
    val suspiciousChatters = c.chat.suspicious.flagged

    /** Sets the author of [item] to monitored or restricted, or back; the chat says whether it worked. */
    fun setLowTrust(item: ChatItem, status: LowTrust) {
        val login = item.login ?: return
        c.chat.setLowTrust(item.channel, login, status)
    }

    /** Who was seen timed out or banned where the user moderates, per channel by lowercase login. */
    val penalizedChatters = c.chat.penalized.penalties

    /** What mods did this session where the user moderates, per channel, newest first. */
    val modActivity = c.chat.modActivity.entries

    /** The channel whose mod activity page is open over the chat; null while none is. */
    val openModActivity = MutableStateFlow<String?>(null)

    /** The channel whose chatter list is open over the chat; null while none is. */
    val openChatters = MutableStateFlow<String?>(null)

    /** Whether the login lets Chatter list who is in a chat; older logins do not. */
    val listsChatters: Boolean get() = c.chat.listsChatters

    /** Who is in [channel]'s chat right now; null when Twitch did not say. */
    suspend fun chattersIn(channel: String): ChatterList? = c.chat.chattersIn(channel)

    /** Puts @[name] into the input, to write in [channel]. */
    fun mentionName(channel: String, name: String) {
        if (settings.value.readOnly) return
        selectSendChannel(channel)
        val (text, cursor) = Autocomplete.insert(input.text, input.selection.start, "@$name")
        composer.input = TextFieldValue(text, TextRange(cursor))
    }

    /** Open unban requests where the user moderates, per channel, oldest first. */
    val unbanRequests = c.chat.unbanRequests.pending

    /** The channel whose unban requests are open over the chat; null while none is. */
    val openUnbanRequests = MutableStateFlow<String?>(null)

    /** Whether the login lets Chatter read and answer unban requests; older logins do not. */
    val answersUnbanRequests: Boolean get() = c.chat.unbanRequests.allowed

    /** Asks Twitch again for [channel]'s open unban requests; [onFailed] if that did not work. */
    fun reloadUnbanRequests(channel: String, onFailed: () -> Unit) {
        viewModelScope.launch { if (!c.chat.unbanRequests.load(channel)) onFailed() }
    }

    /** Unbans the chatter of [request] or turns them down, with [answer] for them; [onFailed] if Twitch refused. */
    fun answerUnbanRequest(channel: String, request: UnbanRequest, approve: Boolean, answer: String?, onFailed: () -> Unit) {
        viewModelScope.launch { if (!c.chat.unbanRequests.resolve(channel, request, approve, answer)) onFailed() }
    }

    /** Whether the login lets Twitch tell Chatter what mods do; older logins do not. */
    val readsModeration: Boolean get() = EventSubPlan.readsModeration(c.auth.account?.scopes)

    /** Ends the timeout or ban of [item]'s author; if Twitch refuses, the chat says why. */
    fun liftPenalty(item: ChatItem) {
        val login = item.login ?: return
        c.chat.runCommand(item.channel, ChatCommand.Unban(login))
    }

    /** Shared Chat partners of every channel currently sharing its chat. */
    val sharedChats = c.chat.sharedChats.sessions
    /** Name and picture of every Shared Chat partner seen so far, by channel id. */
    val chatPartners = c.chat.sharedChats.partners
    val emoteVersion = c.emotes.version
    /** See [me.lesh.chatter.emotes.EmoteRepository.globalVersion]. */
    val globalEmoteVersion = c.emotes.globalVersion
    val blockedUsers = c.blocked.blocked
    val blockedLogins = c.blocked.logins
    val nicknames = c.nicknames.nicknames
    val notes = c.notes.notes
    val savedMessages = c.saved.messages
    val snippets = c.saved.snippets
    val hiddenEmotes = c.hiddenEmotes.hidden
    val hiddenBadges = c.hiddenBadges.hidden
    val hiddenBadgeKinds = c.hiddenBadges.hiddenKinds
    /** Reward titles by reward id, in the user's own channel. */
    val rewardNames = c.chat.rewards.names
    val rules = c.rules.rules
    val inboxMentions = c.inbox.mentions
    val whisperConversations = c.whisperInbox.conversations

    /** Profile pictures of the people in the inbox; see [requestPictures]. */
    val userPictures = c.userPictures.urls

    /** Looks up the pictures of [logins], unless the data saver keeps images off. */
    fun requestPictures(logins: Collection<String>) {
        if (!saveData.value) c.userPictures.request(logins)
    }
    val mentionUnread = c.inbox.unreadCount
    val whisperUnread = c.whisperInbox.unreadCount

    /** The inbox button's badge: both tabs together. */
    val inboxUnread: StateFlow<Int> = combine(mentionUnread, whisperUnread) { m, w -> m + w }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    /**
     * Computed only while the stats page is open; otherwise counting stays two additions per
     * message.
     */
    val stats: StateFlow<Stats> = c.stats.live()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), c.stats.stats.value)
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

    /** What was counted in [year] so far, straight from the counter rather than [stats]. */
    fun yearStats(year: Int): YearStats = c.stats.stats.value.year(year)

    /**
     * The look back shown off from December 1 to January 10, with whether it was opened and whether
     * its card was hidden. Checked against the stored stats, which are at most minutes behind.
     */
    val featuredRecap: StateFlow<FeaturedRecap?> =
        combine(c.stats.stats, c.settings.recapOpenedYear, c.settings.recapHiddenYear) { stats, opened, hidden ->
            stats.featuredRecap()?.let { FeaturedRecap(it, opened = it == opened, hidden = it == hidden) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun hideRecapCard(year: Int) = saveSetting { setRecapHiddenYear(year) }

    /** Null until read, so a mark that is gone does not flash up. */
    val openedNewCategories: StateFlow<Set<String>?> = c.settings.openedNewCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun markNewCategoryOpened(name: String) = saveSetting { addOpenedNewCategory(name) }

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

    // ---- Changing 7TV emotes from their cards --------------------------------------------------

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
    )

    private suspend fun reportSendResult(result: SendResult) {
        when (result) {
            SendResult.NotConnected -> _messages.send(UiMessage(R.string.error_not_connected))
            SendResult.RateLimited -> _messages.send(UiMessage(R.string.error_rate_limited, tone = PillTone.Warning))
            // A command error is shown in the chat.
            SendResult.Ok, SendResult.Empty, SendResult.CommandError -> Unit
        }
    }

    /** The pictures being sent, shared from another app, picked or taken in the input; see [PictureSender]. */
    internal val picture = PictureSender(
        scope = viewModelScope,
        outbox = object : PictureOutbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = try {
                c.imageUploader.upload(picture, target, onProgress)
            } catch (e: IOException) {
                AppLog.w("Upload", "The upload failed", e)
                throw e
            }

            override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) {
                c.uploadHistory.add(picture, uploaded, target.name)
            }

            override val account: String? get() = c.auth.account?.userId

            override suspend fun send(channel: String, text: String, account: String?) =
                c.chat.send(channel, text, replyTo = null, account = account)

            override suspend fun report(result: SendResult) = reportSendResult(result)

            override fun discard(picture: Picture) = c.imageUploader.discard(picture)
        },
        onSent = { requestedChannel.value = it },
    )

    internal val pictureInput = PictureInput(
        scope = viewModelScope,
        files = c.imageUploader,
        open = picture::open,
        openSession = { picture.session.takeIf { picture.isOpen } },
        add = picture::add,
        room = { picture.room },
        tellOnScreen = picture::tell,
        channels = channels,
        sendChannel = { composer.sendChannel },
        removeInfo = { settings.value.removePictureInfo },
        defaultUploader = { uploaderOrDefault(null) },
        tell = { _messages.send(it) },
    )

    val input: TextFieldValue get() = composer.input
    val replyTo: ChatItem? get() = composer.replyTo
    /** See [Composer.replyStarts]. */
    val replyStarts: Int get() = composer.replyStarts
    /** Pages with an unsent draft, marked next to their name. */
    val draftPages: Set<String> get() = composer.draftPages
    /** See [Composer.sendChannel]. */
    val sendChannel: String? get() = composer.sendChannel
    /** See [Composer.sendWait]. */
    val sendWait: SlowWait? get() = composer.sendWait
    /** See [Composer.sendingShown]. */
    val sendingShown: Boolean get() = composer.sendingShown
    /** See [Composer.draftShown]. */
    val draftShown: Int get() = composer.draftShown
    /** See [Composer.tuckedHint]. */
    val tuckedHint: String? get() = composer.tuckedHint

    /**
     * Tucks [command]'s hint in the draft [forDraft] counted as shown, or brings it back with null;
     * a draft swapped out meanwhile is left as it is.
     */
    fun tuckHint(command: String?, forDraft: Int) {
        if (forDraft == composer.draftShown) composer.tuckedHint = command
    }

    internal val inputEmotes = InputEmotes(settings, emoteVersion, hiddenEmotes) { channel ->
        c.emotes.available(channel?.let { c.chat.rooms.id(it) })
    }

    /** The whisper being written in the open conversation; see [WhisperDraft]. */
    internal val whisperDraft = WhisperDraft()

    internal val autocomplete: InputSuggestions = InputSuggestions(
        scope = viewModelScope,
        composer = composer,
        picture = picture,
        whisper = whisperDraft,
        settings = settings,
        botCommands = c.botCommands,
        twitchCommands = c.twitchCommands,
        roleIn = ::roleIn,
        chatters = c.chat::chatters,
        emotesFor = inputEmotes::forChannel,
        whisperNames = c.chat::chattersEverywhere,
        emoji = c.emoji::all,
        rememberEmote = { name -> saveSetting { addRecentEmote(name) } },
    )

    /**
     * True for a bubble's view model. A bubble lives in its notification, so it never clears that
     * notification, or it would close itself.
     */
    var inBubble = false

    /**
     * The page the pager should scroll to: one requested from outside (a notification tap), or one
     * just added or combined.
     */
    val requestedChannel = MutableStateFlow<String?>(null)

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

    /** The search of the chat, opened from the input's menu; null while there is none. */
    val chatSearch = MutableStateFlow<ChatSearchSession?>(null)

    /**
     * Shows the search of [page]: the one still open when it covers that page, so its words and
     * filters stay, or else a new one.
     */
    fun openChatSearch(page: String) {
        chatSearch.update { open ->
            if (open != null && (open.page == page || open.allChannels)) open.copy(shown = true)
            else ChatSearchSession(page)
        }
    }

    /** What [search] finds on [pages] right now; see [me.lesh.chatter.chat.MessageBuffers.search]. */
    suspend fun searchChat(pages: List<String>, search: ChatSearch, nicknames: Map<String, String>): List<SearchHit> =
        c.chat.search(pages, search, nicknames)

    fun changeChatSearch(change: (ChatSearchSession) -> ChatSearchSession) {
        chatSearch.update { it?.let(change) }
    }

    /** Leaves the search for the message [hit]; the hint over the chat leads back. */
    fun openSearchHit(hit: SearchHit) {
        chatSearch.update { it?.copy(shown = false) }
        openMessage(hit.page, hit.item.id)
    }

    fun returnToChatSearch() {
        chatSearch.update { it?.copy(shown = true) }
    }

    /** Hides the search and keeps it for the hint, as when something else opens a chat. */
    fun hideChatSearch() {
        chatSearch.update { it?.copy(shown = false) }
    }

    fun endChatSearch() {
        chatSearch.value = null
    }

    /**
     * The inbox tab requested from outside (shortcut, whisper notification), or null. Cleared by
     * the inbox after switching.
     */
    val requestedInbox = MutableStateFlow<Int?>(null)

    /** The whisper conversation open in the inbox, or null for its tabs. */
    val whisperTarget = MutableStateFlow<WhisperTarget?>(null)

    /**
     * The whisper the open conversation should scroll to and flash, found by the search. Cleared by
     * the conversation once it scrolled there.
     */
    val requestedWhisper = MutableStateFlow<String?>(null)

    /**
     * Opens the conversation with [login] in the inbox, from a user card, a notification, its row
     * or a new whisper; [at] is the id of a whisper to scroll to.
     */
    fun openWhisper(login: String, userId: String?, displayName: String?, at: String? = null) {
        whisperTarget.value = WhisperTarget(login.lowercase(), userId, displayName ?: login)
        requestedWhisper.value = at
        requestedInbox.value = INBOX_TAB_WHISPERS
    }

    fun closeWhisper() {
        whisperTarget.value = null
        requestedWhisper.value = null
    }

    /** Everyone seen in the open channels, to start a whisper with. */
    suspend fun knownChatters(): List<KnownChatter> = c.chat.knownChatters()

    /** [login]'s Twitch account; null if there is none, a failure if Twitch did not answer. */
    suspend fun findUser(login: String): Result<HelixUser?> =
        runCatchingCancellable { c.helix.users(listOf(login)).firstOrNull() }

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    /** One-off feedback for the snackbar. */
    val messages = _messages.receiveAsFlow()

    // Only the latest; an undo for something done earlier is not worth showing any more.
    private val _undoOffers = Channel<UndoOffer>(Channel.CONFLATED)
    /** What was just done and may be taken back, each offered once. */
    val undoOffers = _undoOffers.receiveAsFlow()

    /** Channels whose recent messages just failed to load; the pill says so for a moment. */
    private val historyFailed = MutableStateFlow<Set<String>>(emptySet())

    private val _unreachable = MutableStateFlow<List<String>>(emptyList())
    /** Outside services that just did not answer, by display name; the pill names them for a moment. */
    val unreachable: StateFlow<List<String>> = _unreachable

    init {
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
        viewModelScope.launch {
            c.scheduled.failures.collect { _messages.send(UiMessage(R.string.error_scheduled_failed, it.channel)) }
        }

        // Android may end the process while Chatter is in the background; the drafts come back
        // with the window.
        savedState.get<Bundle>(DRAFTS_KEY)?.getString(DRAFTS_KEY)?.let(composer::restore)
        savedState.setSavedStateProvider(DRAFTS_KEY) { Bundle().apply { putString(DRAFTS_KEY, composer.save()) } }
        savedState.get<Bundle>(PICTURE_KEY)?.getString(PICTURE_KEY)?.let { picture.restore(it, ::uploaderOrDefault) }
        savedState.setSavedStateProvider(PICTURE_KEY) { Bundle().apply { putString(PICTURE_KEY, picture.save()) } }
        viewModelScope.launch { c.imageUploader.discardUnused(restored = picture.pictures.map { it.picture }) }
        viewModelScope.launch {
            combine(c.auth.state, c.auth.accounts, ::Pair).collect { (state, accounts) ->
                if (state == AuthState.Loading) return@collect
                val active = (state as? AuthState.LoggedIn)?.account?.userId
                val shownBefore = composer.draftShown
                composer.useAccount(active, accounts.mapTo(HashSet()) { it.userId })
                // As on a page change: what was suggested belongs to the other account's draft.
                autocomplete.refresh(reset = composer.draftShown != shownBefore)
            }
        }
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

    /**
     * What the pill over [page] says; null while its chat just runs. A state from the start, so a
     * jump to a message knows right away whether the history is still on its way.
     */
    fun chatStatus(page: String): StateFlow<ChatStatus?> =
        combine(c.chat.connectionStatus, c.chat.historyLoading, historyFailed, groups) { connection, loading, failed, groups ->
            statusOf(page, connection, loading, failed, groups)
        }.stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(),
            statusOf(page, c.chat.connectionStatus.value, c.chat.historyLoading.value, historyFailed.value, groups.value),
        )

    private fun statusOf(
        page: String,
        connection: ChatStatus?,
        loading: Set<String>,
        failed: Set<String>,
        groups: Map<String, ChannelGroup>,
    ): ChatStatus? {
        val channels = if (ChannelGroup.isKey(page)) groups[page]?.channels.orEmpty() else listOf(page)
        // The history first: it comes over its own connection, and a jump waits for it.
        return ChatStatus.LoadingHistory.takeIf { channels.any(loading::contains) }
            ?: connection
            ?: ChatStatus.HistoryFailed.takeIf { channels.any(failed::contains) }
    }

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

    /** Asks AICore again; after a system update or once the model has arrived. */
    fun prepareOnDeviceModel() {
        c.scope.launch { c.onDeviceModel.prepare() }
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
        channels.forEach {
            if (!inBubble) c.notifier.clear(it)
            c.chat.clearUnread(it)
            // Reading a channel reads its mentions.
            viewModelScope.launch { c.inbox.markChannelRead(it) }
        }
        // Remembered for after a restart: the chat screen's page, not a bubble's channel.
        if (page != null && !inBubble) rememberLastChannel(page)
        // A suggestion still on its way belongs to the page that was left; the draft that came
        // back gets its own, so a command's hint is there again.
        autocomplete.refresh(reset = true)
    }

    /** Writes in [channel] from now on; it must be one of the page's channels. */
    fun selectSendChannel(channel: String) {
        composer.selectSendChannel(channel)
        autocomplete.refresh()
    }

    /** Tells the chat whose conversation is open, so their whispers arrive read and without a notification. */
    fun showingWhisperConversation(partner: WhisperPartner) {
        c.chat.windows.whisperConversation.value = partner
    }

    /** [partner]'s conversation is gone from the screen; one opened in its place stays. */
    fun leftWhisperConversation(partner: WhisperPartner) {
        c.chat.windows.whisperConversation.compareAndSet(partner, null)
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
            composer.shownChannels.forEach {
                c.chat.clearUnread(it)
                if (!inBubble) c.notifier.clear(it)
            }
        }
    }

    /** The window is gone; it reads nothing any more. */
    override fun onCleared() {
        c.chat.windows.setVisible(this, visible = false, channels = emptySet())
        super.onCleared()
    }

    /**
     * The account's role in [channel], for the commands it can run there. Its own channel counts
     * before Twitch says so.
     */
    private fun roleIn(channel: String): ChatRole =
        if (channel.equals(ownLogin, ignoreCase = true)) ChatRole.Broadcaster else roles.value[channel] ?: ChatRole.Viewer

    /** Every emoji the phone can draw, for the picker. */
    suspend fun emoji(): List<Emoji> = c.emoji.all()

    /** [emoji] without waiting, once they have been read; null before. */
    val emojiReady: List<Emoji>? get() = c.emoji.ready

    /**
     * Mentions the author of [item], in the channel it was written in on a combined chat. False if
     * there is no name or no input to put it in.
     */
    fun mention(item: ChatItem): Boolean {
        if (settings.value.readOnly) return false
        val name = item.displayName ?: item.login ?: return false
        mentionName(item.channel, name)
        return true
    }

    /** The channels the Twitch emotes belong to, by channel id; changes with [emoteVersion]. */
    fun emoteOwners(): Map<String, EmoteOwner> = c.emotes.twitchOwners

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

    /** The Twitch profile of [item]'s author; null if Twitch is unreachable. */
    suspend fun profileOf(item: ChatItem): HelixUser? = item.login?.let { profileOf(it) }

    /** The Twitch profile of [login]; null if Twitch is unreachable. */
    suspend fun profileOf(login: String): HelixUser? =
        runCatchingCancellable { c.helix.users(listOf(login)).firstOrNull() }.getOrNull()

    /** Twitch badge image for the user's role in a channel (moderator sword etc.). */
    fun roleBadge(channel: String, role: ChatRole): Badge? =
        role.badgeTag?.let { c.badges.resolve(c.chat.rooms.id(channel), it, userId = null).firstOrNull() }

    /**
     * Blocks or unblocks on Twitch. Needs the Twitch id from the user card's profile, so it is
     * offered once that loaded.
     */
    fun setBlocked(user: HelixUser, blocked: Boolean) {
        viewModelScope.launch {
            val target = HelixBlockedUser(user.id, user.login, user.displayName)
            if (!c.blocked.setBlocked(target, blocked)) _messages.send(UiMessage(R.string.error_block_failed))
        }
    }

    fun unblock(user: HelixBlockedUser) {
        viewModelScope.launch {
            if (!c.blocked.setBlocked(user, blocked = false)) _messages.send(UiMessage(R.string.error_block_failed))
        }
    }

    /** Blocks someone by typed name; Twitch only takes ids, so the login is looked up first. */
    fun blockByLogin(login: String) {
        viewModelScope.launch {
            val clean = login.trim().removePrefix("@").lowercase()
            val user = runCatchingCancellable { c.helix.users(listOf(clean)).firstOrNull() }.getOrNull()
            if (user == null) {
                _messages.send(UiMessage(R.string.error_user_unknown))
                return@launch
            }
            val target = HelixBlockedUser(user.id, user.login, user.displayName)
            if (!c.blocked.setBlocked(target, blocked = true)) _messages.send(UiMessage(R.string.error_block_failed))
        }
    }

    // ---- Backup ------------------------------------------------------------------------------

    /** The whole configuration as a backup file. */
    fun exportBackup(): String = c.backup.export()

    /** In epoch milliseconds, 0 if there was none; null until read. */
    val lastBackupAt: StateFlow<Long?> = c.settings.lastBackupAt
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun markBackupSaved() = saveSetting { setLastBackupAt(System.currentTimeMillis()) }

    /** The backup in [text], checked but not applied; null if it is not a Chatter backup. */
    suspend fun readBackup(text: String): CheckedBackup? = withContext(Dispatchers.Default) { c.backup.read(text) }

    /** How far the last restore got; null before one and once its result was seen. */
    val restoring: StateFlow<RestoreState?> = c.backup.restoring

    /** Restores a backup from [readBackup] after the user has seen what it changes. */
    fun restoreBackup(backup: SettingsBackup) = c.backup.restore(backup)

    fun dismissRestoreResult() = c.backup.dismissResult()

    // ---- Highlight rules ---------------------------------------------------------------------

    /** The newest messages in memory, for trying a rule on them in the editor. */
    suspend fun messagesToTryRulesOn(): List<ChatItem> = c.chat.newestMessages(RULE_TRY_MESSAGES)

    fun saveRule(rule: ChatRule) {
        viewModelScope.launch { tellIfFull(c.rules.save(rule)) }
    }

    fun deleteRule(rule: ChatRule) {
        viewModelScope.launch { c.rules.delete(rule.id) }
    }

    fun setRuleEnabled(rule: ChatRule, enabled: Boolean) {
        viewModelScope.launch { c.rules.setEnabled(rule.id, enabled) }
    }

    // ---- Mention inbox -----------------------------------------------------------------------

    fun markInboxRead(mention: InboxMention) {
        if (mention.read) return
        viewModelScope.launch { c.inbox.markRead(mention.id) }
    }

    /** Reads the mentions of the channels on screen, as opening them does. */
    fun readShownChannels() {
        composer.shownChannels.forEach { viewModelScope.launch { c.inbox.markChannelRead(it) } }
    }

    /** Mentions currently on screen; one on screen is read, however it came to be unread. */
    fun onMentionsSeen(ids: Set<String>) {
        // Called on every scroll that changes visible mentions, almost always read ones; only
        // unread ones are worth a write.
        if (c.inbox.mentions.value.none { !it.read && it.id in ids }) return
        viewModelScope.launch { c.inbox.markRead(ids) }
    }

    fun markInboxRead() {
        viewModelScope.launch { c.inbox.markAllRead() }
    }

    fun clearInbox() {
        viewModelScope.launch { c.inbox.clear() }
    }

    /** Shows the draft for the conversation with [login]. */
    fun showWhisperDraft(login: String) = whisperDraft.show(c.auth.account?.userId, login)

    /** See [WhisperDraft.leave]. */
    fun leaveWhisperDraft(login: String) = whisperDraft.leave(c.auth.account?.userId, login)

    /** Whispers written in a conversation that Twitch has not accepted yet, or refused. */
    val outgoingWhispers = c.whisperOutbox.whispers

    /**
     * Sends the whisper written to [login] and empties the input; it shows in the conversation
     * while it is sent. False without an account to send it as.
     */
    fun sendWhisper(login: String, userId: String?): Boolean {
        val account = c.auth.account?.userId ?: return false
        val typed = whisperDraft.text
        val text = typed.text.trim()
        if (text.isEmpty()) return true
        c.whisperOutbox.send(account, login, userId, text)
        whisperDraft.sent(account, login, typed)
        return true
    }

    fun retryWhisper(id: String) = c.whisperOutbox.retry(id)

    fun deleteUnsentWhisper(id: String) = c.whisperOutbox.delete(id)

    /** The active account's user id, to tell its whispers being sent from another account's. */
    val ownUserId: String? get() = c.auth.account?.userId

    /** Puts [text] into the whisper to send it again, with the cursor at its end. */
    fun reuseInWhisper(text: String) {
        autocomplete.onWhisperTextChange(TextFieldValue(text, TextRange(text.length)))
    }

    /** See [me.lesh.chatter.chat.ChatRepository.drawWhispers]. */
    suspend fun drawWhispers(whispers: List<InboxWhisper>, drawnBefore: Map<String, DrawnWhisper>): Map<String, DrawnWhisper> =
        c.chat.drawWhispers(whispers, drawnBefore)

    fun markConversationRead(conversation: WhisperConversation) {
        viewModelScope.launch { c.whisperInbox.markConversationRead(conversation) }
    }

    fun clearConversation(conversation: WhisperConversation) {
        viewModelScope.launch { c.whisperInbox.clearConversation(conversation) }
    }

    fun markWhispersRead() {
        viewModelScope.launch { c.whisperInbox.markAllRead() }
    }

    fun clearWhispers() {
        viewModelScope.launch { c.whisperInbox.clear() }
    }

    /** Shows [emote] as its name from now on: in [channel] only, or everywhere for null. */
    fun hideEmote(emote: Emote, channel: String?) {
        viewModelScope.launch { tellIfFull(c.hiddenEmotes.hide(emote, channel)) }
    }

    fun showEmote(hidden: HiddenEmote) {
        viewModelScope.launch { c.hiddenEmotes.show(hidden) }
    }

    /** Leaves every badge of [badge]'s kind out, in every channel. */
    fun hideBadge(badge: Badge) {
        viewModelScope.launch { tellIfFull(c.hiddenBadges.hide(badge)) }
    }

    /** Shows the kind of badge [kind] names again; see [Badge.kind]. */
    fun showBadge(kind: String) {
        viewModelScope.launch { c.hiddenBadges.show(kind) }
    }

    /** One badge of every kind loaded so far; see [me.lesh.chatter.badges.BadgeRepository.knownKinds]. */
    fun knownBadgeKinds(): List<Badge> = c.badges.knownKinds()

    /** Sets a nickname for a chatter in every channel. Blank clears it. */
    fun setNickname(login: String, nickname: String) {
        viewModelScope.launch { tellIfFull(c.nicknames.set(login, nickname)) }
    }

    /** Keeps a private note on a chatter for every channel. Blank removes it. */
    fun setNote(login: String, note: String) {
        viewModelScope.launch { tellIfFull(c.notes.set(login, note)) }
    }

    /** Keeps [item] under Inbox → Saved and says so in the chat. */
    fun saveMessage(item: ChatItem) {
        viewModelScope.launch {
            _messages.send(
                if (c.saved.save(SavedMessage.of(item))) UiMessage(R.string.saved_message_done, tone = PillTone.Success)
                else UiMessage(R.string.saved_messages_full),
            )
        }
    }

    fun unsaveMessage(id: String) {
        viewModelScope.launch { c.saved.remove(id) }
    }

    /** Adds [text] as a snippet, or edits the one with [id]; false when there is no room left. */
    suspend fun putSnippet(text: String, id: String? = null): Boolean = c.saved.putSnippet(text, id)

    fun removeSnippet(id: String) {
        viewModelScope.launch { c.saved.removeSnippet(id) }
    }

    suspend fun drawSaved(saved: List<SavedMessage>): List<ChatItem> = c.chat.drawSaved(saved)

    fun openSaved() {
        requestedInbox.value = INBOX_TAB_SAVED
    }

    fun deleteMessage(item: ChatItem) {
        c.chat.runCommand(item.channel, ChatCommand.Delete(item.id))
    }

    /** [seconds] null pins until the stream ends. */
    fun pinMessage(item: ChatItem, seconds: Int?) {
        c.chat.runCommand(item.channel, ChatCommand.Pin(item.id, seconds))
    }

    fun unpinMessage(pin: PinnedMessage) {
        c.chat.runCommand(pin.item.channel, ChatCommand.Unpin(pin.item.id))
    }

    /** Keeps the pin of [channel] current while the caller runs it, e.g. while it is on screen. */
    suspend fun followPin(channel: String) = c.chat.pins.follow(channel)

    /** [reason] is shown to the chatter; null gives none. */
    fun timeoutUser(item: ChatItem, seconds: Int = 600, reason: String? = null) {
        val login = item.login ?: return
        moderateWithUndo(item, ChatCommand.Timeout(login, seconds, reason))
    }

    /** [reason] is shown to the chatter; null gives none. */
    fun banUser(item: ChatItem, reason: String? = null) {
        val login = item.login ?: return
        moderateWithUndo(item, ChatCommand.Ban(login, reason))
    }

    /** Runs [command] on the author of [item] and, once Twitch took it, offers to take it back. */
    private fun moderateWithUndo(item: ChatItem, command: ChatCommand) {
        val account = c.auth.account
        val name = item.displayName ?: item.login ?: return
        viewModelScope.launch {
            val outcome = c.chat.runCommand(item.channel, command, account).await()
            ModerationUndo.after(item.channel, command, outcome, name, account)?.let { _undoOffers.send(ModerationOffer(it)) }
        }
    }

    /** Lifts the ban or timeout as the account that gave it. If that fails, a pill says so and the chat says why. */
    private fun undoModeration(undo: ModerationUndo) {
        viewModelScope.launch {
            val outcome = c.chat.runCommand(undo.channel, undo.command, undo.account).await()
            if (!outcome.worked) {
                _messages.send(UiMessage(if (undo.timeout) R.string.undo_timeout_failed else R.string.undo_ban_failed, fill = undo.name))
            }
        }
    }

    /**
     * Answers [item] with the next message. False if it cannot be answered, see [canAnswer], and
     * for a guest or while the input is hidden.
     */
    fun startReply(item: ChatItem): Boolean {
        if (c.auth.account == null || settings.value.readOnly) return false
        if (!settings.value.deletedMessages.canAnswer(item)) return false
        composer.startReply(item)
        autocomplete.refresh()
        return true
    }

    fun cancelReply() = composer.cancelReply()

    /** Changes with every follow and every reply in a followed thread; read through [isFollowingThread]. */
    val followedThreads = c.chat.threads.followed

    fun isFollowingThread(threadId: String) = c.chat.threads.isFollowing(threadId)

    fun followThread(threadId: String, follow: Boolean) =
        if (follow) c.chat.threads.follow(threadId) else c.chat.threads.unfollow(threadId)

    fun send() = composer.send()

    /** Messages the active account planned to send later, soonest first. */
    val scheduled: StateFlow<List<ScheduledMessage>> = combine(c.scheduled.messages, c.auth.state) { all, state ->
        val account = (state as? AuthState.LoggedIn)?.account?.userId
        all.filter { it.account == account }.sortedBy { it.sendAt }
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
        val text = composer.input.text.trim()
        if (text.isEmpty()) return true
        val replyTo = composer.replyTo
        c.scope.launch { c.scheduled.add(account, channel, text, replyTo, sendAt) }
        composer.input = TextFieldValue("")
        composer.cancelReply()
        composer.plannedTime = null
        autocomplete.refresh()
        return true
    }

    /** Puts a planned message back into the input to change it; only into an empty one, so nothing typed is lost. */
    fun takeBackScheduled(message: ScheduledMessage) {
        if (composer.input.text.isNotBlank()) return
        viewModelScope.launch {
            val taken = c.scheduled.take(message.id) ?: return@launch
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

    // ---- Bug reports -------------------------------------------------------------------------

    /** The last recorded crash; null if there is none. */
    suspend fun lastCrash(): Crash? = withContext(Dispatchers.IO) { c.crashLog.latest() }

    private val _crashes = MutableStateFlow<List<Crash>?>(null)
    /** The kept crashes, newest first; null until [loadCrashes] has read them. */
    val crashes: StateFlow<List<Crash>?> = _crashes

    fun loadCrashes() {
        viewModelScope.launch(Dispatchers.IO) { _crashes.value = c.crashLog.all() }
    }

    fun deleteCrash(at: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            c.crashLog.delete(at)
            _crashes.value = c.crashLog.all()
        }
    }

    fun clearCrashes() {
        viewModelScope.launch(Dispatchers.IO) {
            c.crashLog.clear()
            _crashes.value = emptyList()
        }
    }

    private val _crashToOffer = MutableStateFlow<Crash?>(null)
    /** A crash since the last start that has not been offered for reporting yet, while the sheet asking is up. */
    val crashToOffer: StateFlow<Crash?> = _crashToOffer

    init {
        viewModelScope.launch(Dispatchers.IO) {
            c.earlierExitsRead.await()
            _crashToOffer.value = c.crashLog.unoffered()
        }
    }

    private val _offeredCrashShown = MutableStateFlow<Crash?>(null)
    /** The crash the start asked about, while it is open after "Show it"; here so it outlasts turning the phone. */
    val offeredCrashShown: StateFlow<Crash?> = _offeredCrashShown

    /** Asked once per crash, whatever the answer. */
    fun crashOffered() {
        val crash = _crashToOffer.value ?: return
        _crashToOffer.value = null
        viewModelScope.launch(Dispatchers.IO) { c.crashLog.markOffered(crash.at) }
    }

    fun showOfferedCrash(crash: Crash?) {
        _offeredCrashShown.value = crash
    }

    /** App and device details for bug reports. */
    val device: DeviceInfo = DeviceInfo.current(shownVersion, BuildConfig.VERSION_CODE)

    // ---- Channels ----------------------------------------------------------------------------

    fun addChannel(name: String) {
        viewModelScope.launch {
            when (val added = c.channels.add(name)) {
                ChannelRepository.Added.NotAChannel -> _messages.send(UiMessage(R.string.error_invalid_channel))
                ChannelRepository.Added.NoRoom -> tellIfFull(room = false)
                is ChannelRepository.Added.Channel -> {
                    requestedChannel.value = added.login
                    c.channels.refreshLive()
                }
            }
        }
    }

    /**
     * Removes a channel or combined chat (by key) and offers undo; its name, settings and places in
     * combined chats are a lot to lose to a slip.
     */
    fun removeChannel(page: String) {
        chatSearch.update { search -> search?.takeIf { it.page != page } }
        val info = c.channels.info.value
        val name = c.channels.groups.value[page]?.displayName(info) ?: info[page]?.displayName ?: page
        viewModelScope.launch {
            val removed = c.channels.remove(page) ?: return@launch
            _undoOffers.send(Removal(name, removed))
        }
    }

    fun undo(offer: UndoOffer) = when (offer) {
        is Removal -> undoRemoval(offer)
        is ModerationOffer -> undoModeration(offer.undo)
    }

    /** Puts back what [removal] took and scrolls to it. */
    private fun undoRemoval(removal: Removal) {
        viewModelScope.launch {
            c.channels.putBack(removal.removed)
            requestedChannel.value = removal.removed.page
        }
    }

    /**
     * Creates a combined chat of [channels], or changes the one [key] names. A new one is opened
     * right away, like a newly added channel.
     */
    fun saveGroup(key: String?, name: String, channels: Collection<String>) {
        viewModelScope.launch {
            val saved = c.channels.saveGroup(key, name, channels)
            tellIfFull(room = saved != null)
            if (key == null && saved != null) requestedChannel.value = saved
        }
    }

    fun setUnreadInTitleBar(v: Boolean) = saveSetting { setUnreadInTitleBar(v) }
    fun setChannelTabs(v: Boolean) = saveSetting { setChannelTabs(v) }
    fun setHaptics(v: Boolean) = saveSetting { setHaptics(v) }
    fun setKeepScreenOn(v: Boolean) = saveSetting { setKeepScreenOn(v) }
    fun setKeepScreenOnWhenQuiet(v: Boolean) = saveSetting { setKeepScreenOnWhenQuiet(v) }
    fun setSeasonalAppIcons(v: Boolean) = saveSetting { setSeasonalAppIcons(v) }
    val appIcon: StateFlow<AppIcon> = c.appIcons.current
    fun pickAppIcon(icon: AppIcon) {
        viewModelScope.launch { c.appIcons.pick(icon) }
    }
    fun setBubbles(v: Boolean) = saveSetting { setBubbles(v) }
    fun setCloseWithApp(v: Boolean) = saveSetting { setCloseWithApp(v) }
    fun setLiveNotifications(v: Boolean) = saveSetting { setLiveNotifications(v) }

    val liveAlerts = c.channels.liveAlerts

    fun setLiveAlert(login: String, enabled: Boolean) {
        viewModelScope.launch { c.channels.setLiveAlert(login, enabled) }
    }

    /** Every channel the account follows, for the live notification page; null without an answer. */
    suspend fun followedChannelList(): List<HelixFollowedChannel>? {
        val userId = c.auth.account?.userId ?: return null
        return runCatchingCancellable { c.helix.followedChannels(userId) }.getOrNull()
    }

    /**
     * Opens a channel from a live notification. One that is not in the list is added, but only if
     * Chatter notified about it: any app can start Chatter with this extra.
     */
    fun openLiveChannel(login: String) {
        when {
            login in c.channels.channels.value -> requestedChannel.value = login
            c.liveAlerts.wasNotified(login) -> addChannel(login)
        }
    }

    fun setSenderAvatars(v: Boolean) = saveSetting { setSenderAvatars(v) }

    fun setBadgeProvider(provider: BadgeProvider, enabled: Boolean) {
        saveSetting { updateBadgeProviders { if (enabled) it + provider else it - provider } }
    }

    fun setEmoteProvider(provider: EmoteProvider, enabled: Boolean) {
        saveSetting { updateEmoteProviders { if (enabled) it + provider else it - provider } }
    }

    fun setGlobalEmotes(provider: EmoteProvider, on: Boolean) = saveSetting { setGlobalEmotes(provider, on) }

    fun setTimestamps(v: TimestampFormat) = saveSetting { setTimestamps(v) }
    fun setNameStyle(v: NameStyle) = saveSetting { setNameStyle(v) }
    fun setMessageTap(v: TapAction) = saveSetting { setMessageTap(v) }
    fun setNameTap(v: TapAction) = saveSetting { setNameTap(v) }
    fun setCopyFirst(v: Boolean) = saveSetting { setCopyFirst(v) }
    fun setUserCardButtonsFirst(v: Boolean) = saveSetting { setUserCardButtonsFirst(v) }
    fun setCatchUpSummary(v: Boolean) = saveSetting { setCatchUpSummary(v) }
    fun setAssistantActions(v: Boolean) = saveSetting { setAssistantActions(v) }
    fun setColorfulCategories(v: Boolean) = saveSetting { setColorfulCategories(v) }
    fun setSendRepeats(v: Boolean) = saveSetting { setSendRepeats(v) }
    fun setDeletedMessages(v: DeletedMessages) = saveSetting { setDeletedMessages(v) }
    fun setEmoteSuggestions(v: Boolean) = saveSetting { setEmoteSuggestions(v) }
    fun setMentionWithAt(v: Boolean) = saveSetting { setMentionWithAt(v) }

    fun setBuildStripe(v: Boolean) = saveSetting { setBuildStripe(v) }
    fun setAlwaysCountCharacters(v: Boolean) = saveSetting { setAlwaysCountCharacters(v) }
    fun setReadOnly(v: Boolean) = saveSetting { setReadOnly(v) }
    fun setUserSuggestions(v: Boolean) = saveSetting { setUserSuggestions(v) }
    fun setBotCommands(bot: Bot, on: Boolean) = saveSetting { setBotCommands(bot, on) }

    fun setChannelUnreadVisible(login: String, visible: Boolean) {
        viewModelScope.launch { c.channels.setUnreadVisible(login, visible) }
    }

    fun setChannelNotify(login: String, enabled: Boolean) {
        viewModelScope.launch { c.channels.setNotify(login, enabled) }
    }

    /** Loads the emotes again, those of [channel] and the ones usable everywhere; returns when done. */
    suspend fun reloadEmotes(channel: String?) {
        c.chat.reloadEmotes(listOfNotNull(channel)).join()
    }

    fun renameChannel(login: String, name: String) {
        viewModelScope.launch { c.channels.rename(login, name) }
    }

    /** The Twitch name, to show what clearing a custom name restores. */
    fun twitchName(login: String): String = c.channels.twitchName(login)

    /** Moves a channel or combined chat (by key). */
    fun moveChannel(page: String, delta: Int) {
        viewModelScope.launch { c.channels.move(page, delta) }
    }

    suspend fun searchChannels(query: String): List<HelixChannelSearch> = c.channels.search(query)

    /** The channels the user moderates that are not open yet; empty for guests. */
    suspend fun moderatedChannelsToAdd(): List<HelixChannelSearch> {
        val account = c.auth.account ?: return emptyList()
        if (!TwitchScopes.allows(account.scopes, "user:read:moderated_channels")) return emptyList()
        val open = c.channels.channels.value.toSet()
        return c.channels.moderated(account.userId).filter { it.login.lowercase() !in open }
    }

    // ---- Login / settings ----------------------------------------------------------------------

    /** Writes a setting off the main thread; the screen follows through [settings]. */
    private fun saveSetting(write: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { c.settings.write() }
    }

    /** Says that a list takes no more when what was just added found no [room] in it. */
    private suspend fun tellIfFull(room: Boolean) {
        if (!room) _messages.send(UiMessage(R.string.list_full))
    }

    fun loginUrl(): String = c.auth.authorizeUrl()

    /** Twitch's login page for another account; it has to ask who logs in. */
    fun addAccountUrl(): String = c.auth.authorizeUrl(forceVerify = true)

    /**
     * Twitch's login page to log the active account in again, for a login that lacks scopes. The
     * old token is revoked once the new one is in.
     */
    fun reauthorizeUrl(): String = c.auth.authorizeUrl(forceVerify = true)

    suspend fun handleRedirect(url: String, authorizeUrl: String): Result<Unit>? = c.auth.handleRedirect(url, authorizeUrl)

    /** See AuthRepository.addPastedToken. */
    suspend fun logInWithPastedToken(text: String): Result<Unit>? = c.auth.addPastedToken(text)

    /** See AuthRepository.ownerOfPasted. */
    suspend fun ownerOfPastedToken(text: String): Result<TokenOwner>? = c.auth.ownerOfPasted(text)

    private val _linkedLogin = MutableStateFlow<LinkedLogin?>(null)

    /** A login handed over by the Chatter website, waiting for the user's yes; see LinkedLoginDialog. */
    val linkedLogin: StateFlow<LinkedLogin?> = _linkedLogin

    fun offerLinkedToken(token: String) {
        _linkedLogin.value = LinkedLogin.Checking(token)
        viewModelScope.launch {
            val owner = c.auth.ownerOf(token)
            // A newer link or a cancel came in meanwhile.
            if (_linkedLogin.value != LinkedLogin.Checking(token)) return@launch
            _linkedLogin.value = owner.fold({ LinkedLogin.Ready(token, it) }, { LinkedLogin.Failed(token, it) })
        }
    }

    fun acceptLinkedLogin() {
        val ready = _linkedLogin.value as? LinkedLogin.Ready ?: return
        _linkedLogin.value = LinkedLogin.Saving(ready.token, ready.login)
        viewModelScope.launch {
            val result = c.auth.addLinkedToken(ready.token)
            _linkedLogin.value = result.exceptionOrNull()?.let { LinkedLogin.Failed(ready.token, it) }
        }
    }

    fun dismissLinkedLogin() {
        val token = _linkedLogin.value?.token ?: return
        _linkedLogin.value = null
        // On the container's scope, so leaving the app right after still revokes it.
        c.scope.launch { c.auth.discardLinkedToken(token) }
    }

    /** Reads chats without an account; see AuthState.Guest. */
    fun continueAsGuest() {
        viewModelScope.launch { c.auth.continueAsGuest() }
    }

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
            addChannel(channel)
        }
    }

    fun logout() {
        viewModelScope.launch { c.accountLifecycle.logout() }
    }

    /** Acts as another logged-in account from now on. */
    fun switchAccount(userId: String) {
        viewModelScope.launch { c.auth.switchTo(userId) }
    }

    /** Logs one account out, active or not, or removes one whose login ended. */
    fun removeAccount(userId: String) {
        viewModelScope.launch { c.accountLifecycle.remove(userId) }
    }

    /** Refreshes the stored profiles of all accounts, unless that happened within the last day. */
    fun refreshAccounts() {
        viewModelScope.launch { c.auth.refreshProfilesIfStale() }
    }

    fun setFontSize(v: Float) = saveSetting { setFontSize(v) }
    fun setLineSpacing(v: LineSpacing) = saveSetting { setLineSpacing(v) }
    fun setEmoteSize(v: EmoteSize) = saveSetting { setEmoteSize(v) }
    fun setMessageLimit(v: Int) = saveSetting { setMessageLimit(v) }

    /** Adds highlight words. Commas split, so a pasted list becomes separate words. */
    fun addMentionKeyword(input: String) = saveSetting { tellIfFull(updateMentionKeywords { withWords(it, input) ?: it }) }

    fun removeMentionKeyword(word: String) {
        saveSetting { updateMentionKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
    }

    fun addMuteKeyword(input: String) = saveSetting { tellIfFull(updateMuteKeywords { withWords(it, input) ?: it }) }

    fun removeMuteKeyword(word: String) {
        saveSetting { updateMuteKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
    }

    /** The list with [input] added, or null if it holds nothing new. */
    private fun withWords(current: List<String>, input: String): List<String>? {
        val added = input.split(',').map { it.trim() }
            .filter { it.isNotEmpty() && current.none { word -> word.equals(it, ignoreCase = true) } }
            .distinctBy { it.lowercase() }
        return if (added.isEmpty()) null else current + added
    }

    fun setThemeMode(v: ThemeMode) = saveSetting { setThemeMode(v) }
    fun setDynamicColor(v: Boolean) = saveSetting { setDynamicColor(v) }

    /** Reads the battery settings again, e.g. after the user changed them. */
    fun refreshBatteryRestrictions() = c.backgroundHealth.refresh()

    fun dismissBackgroundStop() = c.backgroundHealth.dismiss()

    fun setMobileData(v: MobileData) = saveSetting { setMobileData(v) }
    fun setPureBlack(v: Boolean) = saveSetting { setPureBlack(v) }
    fun setSpecialMessage(kind: SpecialMessage, on: Boolean) = saveSetting { setSpecialMessage(kind, on) }
    fun setNameColors(v: NameColorPalette) = saveSetting { setNameColors(v) }
    fun setAlternateBackground(v: Boolean) = saveSetting { setAlternateBackground(v) }
    fun setMessageDividers(v: Boolean) = saveSetting { setMessageDividers(v) }
    fun setHighlightColor(v: Int) = saveSetting { setHighlightColor(v) }
    fun setSmoothScrolling(v: Boolean) = saveSetting { setSmoothScrolling(v) }
    fun setInlineImages(v: Boolean) = saveSetting { setInlineImages(v) }
    fun setLinksInApp(v: Boolean) = saveSetting { setLinksInApp(v) }
    fun setPostsInTheirApp(v: Boolean) = saveSetting { setPostsInTheirApp(v) }
    fun setLinksFullScreen(v: Boolean) = saveSetting { setLinksFullScreen(v) }
    fun setChatAboveLinks(v: Boolean) = saveSetting { setChatAboveLinks(v) }
    fun setUploader(v: UploadTarget) = saveSetting { setUploader(v.id) }
    fun setRemovePictureInfo(v: Boolean) = saveSetting { setRemovePictureInfo(v) }
    fun setRecentUploadsKept(v: Int) = viewModelScope.launch {
        c.settings.setRecentUploadsKept(v)
        c.uploadHistory.keepAtMost(v)
    }

    /** The upload sites, the user's own ones and the keys given to the preset ones. */
    val uploaderSetup = c.uploaders.setup

    /** Gives a preset site the user's key, or takes it back with a blank one. */
    fun setUploaderKey(preset: PresetUploader, key: String) = viewModelScope.launch {
        c.uploaders.update { setup ->
            val trimmed = key.trim()
            setup.copy(keys = if (trimmed.isEmpty()) setup.keys - preset.id else setup.keys + (preset.id to trimmed))
        }
    }

    /** Adds a site of the user's own, or replaces the one with the same id; returns its id. */
    fun saveCustomUploader(id: String?, host: UploadHost): String {
        val saved = CustomUploader(id ?: UUID.randomUUID().toString(), host)
        viewModelScope.launch {
            c.uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == saved.id } + saved) }
        }
        return saved.id
    }

    fun removeCustomUploader(id: String) = viewModelScope.launch {
        c.uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == id }) }
        if (settings.value.uploader == id) c.settings.setUploader(PresetUploader.Nuuls.id)
    }

    /** The site [id], or the one from the settings; waits until both are read after a start. */
    internal suspend fun uploaderOrDefault(id: String?): UploadTarget? =
        c.uploaders.stored().targetOrDefault(id, c.settings.stored().uploader)

    /** Whether the channel list was read, so an empty one means no channel is open. */
    val channelsLoaded = c.channels.loaded

    /** A settings page to open over the current screen, cleared by the settings once open. */
    internal val requestedSettingsPage = MutableStateFlow<SettingsSubPage?>(null)

    /** True while Twitch's login page is to open over the settings, which clear it. */
    internal val requestedLogin = MutableStateFlow(false)

    /** Opens the login for an account whose login ended. */
    fun logInAgain() {
        requestedLogin.value = true
    }

    fun markEndedSeen(userId: String) {
        viewModelScope.launch { c.auth.markEndedSeen(userId) }
    }

    /** The screen a debug link asked for; AppRoot clears it, or the settings for one of theirs. */
    internal val requestedDevLink = MutableStateFlow<DevLink?>(null)

    fun openUploaderSettings() {
        requestedSettingsPage.value = SettingsSubPage.ImageUploader
    }

    /** The last pictures uploaded, newest first. */
    val recentUploads = c.uploadHistory.uploads

    fun uploadPreview(upload: RecentUpload) = c.uploadHistory.preview(upload)

    /**
     * Deletes [upload] from its site and from the list. A site the user set up only gets its
     * deletion page opened, by the caller; the entry then leaves the list here.
     */
    fun deleteUpload(upload: RecentUpload) {
        val inBrowser = upload.deletion?.inBrowser ?: return
        viewModelScope.launch {
            val deleted = inBrowser || c.uploadHistory.decryptedDeletion(upload.id)
                ?.let { runCatchingCancellable { c.imageUploader.delete(it) }.getOrDefault(false) } == true
            if (deleted) c.uploadHistory.remove(upload.id) else _messages.send(UiMessage(R.string.upload_delete_failed))
        }
    }
    fun setShowGifs(v: Boolean) = saveSetting { setShowGifs(v) }
    fun setPostSite(site: PostSite, on: Boolean) = saveSetting { setPostSite(site, on) }
    fun setBlurNsfwPosts(v: Boolean) = saveSetting { setBlurNsfwPosts(v) }
    fun updatePostCard(site: PostSite, change: (PostCardSettings) -> PostCardSettings) = saveSetting { updatePostCard(site, change) }
    fun setFullLinks(v: Boolean) = saveSetting { setFullLinks(v) }
    fun setSiteIcons(v: Boolean) = saveSetting { setSiteIcons(v) }
    fun setSiteIconSource(source: SiteIconSource, on: Boolean) = saveSetting { setSiteIconSource(source, on) }
    fun moveSiteIconSource(source: SiteIconSource, by: Int) = saveSetting { moveSiteIconSource(source, by) }
    fun setUserCardAttachments(v: Boolean) = saveSetting { setUserCardAttachments(v) }
    fun setWhispersInChat(v: Boolean) = saveSetting { setWhispersInChat(v) }

    /** Turns whatever was pasted into bare hosts. */
    fun addImageHost(input: String) {
        val added = input.split(',').map { ImageLinks.cleanHost(it) }.filter { it.isNotEmpty() }.distinct()
        val (usable, unusable) = added.partition(ImageLinks::isPlainHost)
        if (unusable.isNotEmpty()) refuseImageHost()
        if (usable.isEmpty()) return
        saveSetting { tellIfFull(updateImageHosts { current -> current + usable.filter { it !in current } }) }
    }

    /** A name without a dot would stand for every site under it, and a backup drops it for that. */
    private fun refuseImageHost() {
        viewModelScope.launch { _messages.send(UiMessage(R.string.settings_image_hosts_invalid)) }
    }

    fun removeImageHost(host: String) = saveSetting { updateImageHosts { it - host } }

    /** Edits [old] in place, keeping the user's order. */
    fun editImageHost(old: String, input: String) {
        val host = ImageLinks.cleanHost(input)
        if (host.isEmpty() || host == old) return
        if (!ImageLinks.isPlainHost(host)) return refuseImageHost()
        viewModelScope.launch {
            c.settings.updateImageHosts { current ->
                val at = current.indexOf(old)
                when {
                    at < 0 -> current
                    // Already in the list further down; would be listed twice.
                    host in current -> current - old
                    else -> current.toMutableList().also { it[at] = host }
                }
            }
        }
    }

    /** Back to the default hosts. */
    fun resetImageHosts() = saveSetting { updateImageHosts { ImageLinks.DEFAULT_HOSTS } }

    fun setCarouselChannels(v: Boolean) = saveSetting { setCarouselChannels(v) }
    fun setEmotesEnabled(v: Boolean) = saveSetting { setEmotesEnabled(v) }
    fun setZeroWidthEmotes(v: Boolean) = saveSetting { setZeroWidthEmotes(v) }
    fun setShowUnlisted7tv(v: Boolean) = saveSetting { setShowUnlisted7tv(v) }
    fun setSevenTvEvents(v: Boolean) = saveSetting { setSevenTvEvents(v) }
    fun setSevenTvPaints(v: Boolean) = saveSetting { setSevenTvPaints(v) }
    fun setFfzChannelBadges(v: Boolean) = saveSetting { setFfzChannelBadges(v) }
    fun setFfzEffects(v: Boolean) = saveSetting { setFfzEffects(v) }
    fun setLoadHistory(v: Boolean) = saveSetting { setLoadHistory(v) }
    fun setAnimatedEmotes(v: Boolean) = saveSetting { setAnimatedEmotes(v) }
    fun setSlowIdleEmotes(v: Boolean) = saveSetting { setSlowIdleEmotes(v) }

    suspend fun storageReport() = c.storage.measure()

    suspend fun clearCache() = c.storage.clearCache()

    fun resetStats() {
        viewModelScope.launch { c.stats.reset() }
    }

    /** The update notes were seen and should not come back. */
    fun markChangelogRead() = c.changelog.markRead()

    fun markNotificationIntroSeen() = saveSetting { setNotificationIntroSeen() }

    fun finishOnboarding() = saveSetting { setOnboardingSeen(true) }

    /** For the developer page: the onboarding comes up again as on a fresh install. */
    fun showOnboardingAgain() = saveSetting { setOnboardingSeen(false) }

    suspend fun debugStats() = c.debugStats.snapshot()

    suspend fun collectGarbage() = c.debugStats.collectGarbage()

    /** A newer GitHub release, for the GitHub APK; null otherwise. */
    val availableUpdate = c.updates.available

    fun checkForUpdate() = c.updates.checkIfDue()

    fun setUpdateCheck(v: Boolean) {
        viewModelScope.launch {
            c.settings.setUpdateCheck(v)
            // After a long time off, the stored answer may be stale.
            if (v) c.updates.checkIfDue()
        }
    }

    private companion object {
        /** How long a channel must stay on screen to be remembered as the last one. */
        const val LAST_CHANNEL_DELAY_MS = 1_500L

        /** How long the pill shows a warning. */
        const val NOTICE_SHOWN_MS = 4_000L

        /** Where the drafts are kept when Android saves the window. */
        const val DRAFTS_KEY = "drafts"
        const val PICTURE_KEY = "picture"

        /** Enough to show what a rule finds in a busy chat, few enough to try on every keystroke. */
        const val RULE_TRY_MESSAGES = 300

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
