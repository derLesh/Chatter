package me.lesh.chatter

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.maxBitmapSize
import coil3.serviceLoaderEnabled
import coil3.size.Size
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.ai.OnDeviceModel
import me.lesh.chatter.assistant.AssistantAccess
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AccountBound
import me.lesh.chatter.auth.AccountLifecycle
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.DevLogin
import me.lesh.chatter.auth.LoginEndingReminder
import me.lesh.chatter.auth.LoginTimes
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.badges.HiddenBadgeRepository
import me.lesh.chatter.badges.SevenTvCosmeticsFile
import me.lesh.chatter.badges.TwitchBadgeFiles
import me.lesh.chatter.changelog.ChangelogRepository
import me.lesh.chatter.channels.BlockListFiles
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelAboutSource
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.ChannelSettings
import me.lesh.chatter.channels.ChannelSorting
import me.lesh.chatter.chat.AnsweredElsewhere
import me.lesh.chatter.chat.AppChatNotices
import me.lesh.chatter.chat.BlueskyPostSource
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotListFiles
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRepository
import me.lesh.chatter.chat.ChatterRegistry
import me.lesh.chatter.chat.CommandExecutor
import me.lesh.chatter.chat.DeliveredSends
import me.lesh.chatter.chat.EmoteOptions
import me.lesh.chatter.chat.InboxChange
import me.lesh.chatter.chat.MentionCopy
import me.lesh.chatter.chat.MentionEvent
import me.lesh.chatter.chat.MentionInboxRepository
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.chat.MissedMentions
import me.lesh.chatter.chat.NicknameRepository
import me.lesh.chatter.chat.NoteRepository
import me.lesh.chatter.chat.PostRepository
import me.lesh.chatter.chat.PreferencesScheduledStore
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.ScheduledMessages
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.SevenTvPostSource
import me.lesh.chatter.chat.TwitchAnswer
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.chat.TwitchPostSource
import me.lesh.chatter.chat.UserPictures
import me.lesh.chatter.chat.WhisperFiles
import me.lesh.chatter.chat.WhisperInboxRepository
import me.lesh.chatter.chat.WhisperOutbox
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.WhisperResult
import me.lesh.chatter.chat.WhisperSender
import me.lesh.chatter.chat.XPostSource
import me.lesh.chatter.chat.YouTubePostSource
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.EarlierExits
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.debug.AppWatch
import me.lesh.chatter.debug.DebugStats
import me.lesh.chatter.debug.HttpLog
import me.lesh.chatter.emotes.CheermoteFiles
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmojiRepository
import me.lesh.chatter.emotes.EmoteListFiles
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.emotes.HiddenEmoteRepository
import me.lesh.chatter.emotes.SevenTvEditing
import me.lesh.chatter.emotes.SevenTvEventClient
import me.lesh.chatter.emotes.SevenTvLiveUpdates
import me.lesh.chatter.emotes.SevenTvPresence
import me.lesh.chatter.emotes.StillFiles
import me.lesh.chatter.emotes.TwitchEmoteFiles
import me.lesh.chatter.eventsub.EventSubClient
import me.lesh.chatter.eventsub.EventSubFeeds
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.BlueskyApi
import me.lesh.chatter.net.BotApi
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.ConnectionsPerNetwork
import me.lesh.chatter.net.DataSaving
import me.lesh.chatter.net.FxTwitterApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.ImageRedirects
import me.lesh.chatter.net.ImageSizeLimit
import me.lesh.chatter.net.NetworkLoss
import me.lesh.chatter.net.PictureMemory
import me.lesh.chatter.net.PictureMemoryLimit
import me.lesh.chatter.net.SentOnce
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.SevenTvApi
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.net.YouTubeApi
import me.lesh.chatter.net.sendWithin
import me.lesh.chatter.service.BackgroundHealth
import me.lesh.chatter.service.ChatNotifier
import me.lesh.chatter.service.LiveAlerts
import me.lesh.chatter.service.NotificationAnswers
import me.lesh.chatter.service.ScheduledSendAlarm
import me.lesh.chatter.settings.BackupManager
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.stats.StatsRepository
import me.lesh.chatter.storage.AllKeptLists
import me.lesh.chatter.storage.KeepingStore
import me.lesh.chatter.storage.StorageUsage
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.ui.bubble.BubbleDrafts
import me.lesh.chatter.ui.chat.GlideWatch
import me.lesh.chatter.ui.chat.KeyboardHeight
import me.lesh.chatter.ui.chat.PaintImages
import me.lesh.chatter.ui.chat.PictureWaits
import me.lesh.chatter.ui.chat.SharedEmotes
import me.lesh.chatter.update.PlayUpdateRepository
import me.lesh.chatter.update.UpdateRepository
import me.lesh.chatter.update.newerVersionOnPlay
import me.lesh.chatter.upload.CAMERA_FOLDER
import me.lesh.chatter.upload.ImageUploader
import me.lesh.chatter.upload.UploadHistory
import me.lesh.chatter.upload.UploaderStore
import me.lesh.chatter.util.AppIconSwitcher
import me.lesh.chatter.util.ChannelIcons
import me.lesh.chatter.util.ChannelShortcuts
import me.lesh.chatter.util.LauncherIcon
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.time.measureTime

// Settings, channels and saved messages move to a new phone under these names; see
// data_extraction_rules.xml.
private val Context.authStore by store("auth")
private val Context.channelStore by store("channels")
private val Context.settingsStore by store("settings")
private val Context.nicknameStore by store("nicknames")
private val Context.inboxStore by store("inbox")
private val Context.ruleStore by store("rules")
private val Context.statsStore by store("stats")
private val Context.healthStore by store("background_health")
private val Context.scheduledStore by store("scheduled_messages")
private val Context.savedStore by store(SavedMessages.STORE_NAME)

/**
 * A preference store that starts over empty if its file cannot be parsed. Without the handler every
 * read would throw and the app would crash on each start until all its data was cleared.
 */
private fun store(name: String) = preferencesDataStore(
    name,
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        AppLog.e("AppContainer", "The $name store could not be read and starts over empty", e)
        emptyPreferences()
    },
)

/**
 * Creates and wires all long-lived objects (manual dependency injection). Lives as long as the
 * process; reach it via `(application as ChatterApp).container`.
 */
class AppContainer(
    private val context: Context,
    /** The last few crashes, for bug reports; see [CrashLog]. */
    val crashLog: CrashLog,
    /** See [me.lesh.chatter.util.isFirstStart]; decided before any store is written. */
    private val firstStart: Boolean,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Done once the start has read how earlier runs ended, so a hang found there can be offered too. */
    val earlierExitsRead = CompletableDeferred<Unit>()

    private val connectionsPerNetwork = ConnectionsPerNetwork()

    private val baseHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // Emote and badge lists are a few hundred kilobytes and requested on every start and join.
        // Most providers let an unchanged list come from here; 7TV sends its own in full every time.
        .cache(Cache(context.cacheDir.resolve("http"), HTTP_CACHE_BYTES))
        .addInterceptor(connectionsPerNetwork)
        .build()

    val http: OkHttpClient = baseHttp.newBuilder().addInterceptor(HttpLog("Http")).addNetworkInterceptor(SentOnce).build()

    // Same pool, no read timeout: the chat socket may be silent for minutes.
    private val socketHttp: OkHttpClient = baseHttp.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .addInterceptor(HttpLog("Socket"))
        .build()

    // Coil has its own disk cache; images in the response cache would be stored twice and push out
    // the lists it is meant for.
    private val imageHttp: OkHttpClient = baseHttp.newBuilder()
        .cache(null)
        .followRedirects(false)
        // First, so it sees what the size limit refuses too.
        .addInterceptor(HttpLog("Images", AppLog.Level.Verbose))
        .addInterceptor(ImageRedirects)
        .addInterceptor(ImageSizeLimit(MAX_IMAGE_BYTES))
        .build()

    /** Collects unreachable services so the screen can report each once. */
    val trouble = ServiceTrouble()

    /** What the phone had no room for; tried again whenever the app comes on or leaves the screen. */
    val unsaved = UnsavedChanges()
    private val authStore = KeepingStore("auth", context.authStore, unsaved)
    private val channelStore = KeepingStore("channels", context.channelStore, unsaved)
    private val settingsStore = KeepingStore("settings", context.settingsStore, unsaved)
    private val nicknameStore = KeepingStore("nicknames", context.nicknameStore, unsaved)
    private val inboxStore = KeepingStore("inbox", context.inboxStore, unsaved)
    private val ruleStore = KeepingStore("rules", context.ruleStore, unsaved)
    private val statsStore = KeepingStore("stats", context.statsStore, unsaved, tellUser = false)
    private val healthStore = KeepingStore("background_health", context.healthStore, unsaved, tellUser = false)
    private val scheduledStore = KeepingStore("scheduled_messages", context.scheduledStore, unsaved)
    private val savedStore = KeepingStore(SavedMessages.STORE_NAME, context.savedStore, unsaved)

    val settings = SettingsRepository(settingsStore, scope)
    /** False while a setting is only in memory, for where no toast of [unsaved] shows. */
    val settingsSaved: Boolean get() = settingsStore.saved
    val auth = AuthRepository(authStore, http)
    val helix = HelixApi(http, renew = auth::renewed) { auth.freshToken() }.also { auth.helix = it }
    /** Logins that end within a week and cannot renew themselves. */
    val endingLogins: StateFlow<List<Account>> =
        LoginTimes.endingSoon(auth.accounts).stateIn(scope, SharingStarted.Eagerly, emptyList())
    val thirdParty = ThirdPartyApi(http)
    /** The picture being sent sits in the cache; what was uploaded is listed in files, not backed up. */
    val imageUploader = ImageUploader(
        http,
        context.contentResolver,
        context.cacheDir.resolve("picture"),
        // The folder res/xml/shared_files.xml lets the camera app write into.
        cameraDir = context.cacheDir.resolve(CAMERA_FOLDER),
        ownFiles = "${context.packageName}.files",
    )
    val pictureMemory = PictureMemory(
        phoneMemory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem,
    )
    val uploadHistory = UploadHistory(
        context.filesDir.resolve("uploads"),
        scope,
        unsaved,
        // As stored: right after the start the settings still hold the default, which would cut a longer list.
        keep = { settings.stored().recentUploadsKept },
        makePreview = { picture, file ->
            pictureMemory.check(picture.file)
            UploadHistory.writePreview(picture, file)
        },
    )
    val uploaders = UploaderStore(context.filesDir.resolve("uploads/uploaders.json"), scope, unsaved)
    val botCommands = BotCommands(
        BotApi(http),
        BotListFiles(context.cacheDir.resolve("bot-commands")),
        scope,
        botsOn = { settings.stored().botCommands },
    )
    val twitchCommands = TwitchCommands { context.getString(it) }
    private val sevenTvApi = SevenTvApi(http)
    /** Posts for the cards that replace their links, one source per site. */
    val posts = PostRepository(
        listOf(
            XPostSource(FxTwitterApi(http)),
            BlueskyPostSource(BlueskyApi(http)),
            YouTubePostSource(YouTubeApi(http)),
            TwitchPostSource(helix),
            SevenTvPostSource(sevenTvApi),
        ),
        scope,
    )
    private val emoteListFiles = EmoteListFiles(context.cacheDir.resolve("emote-lists"))
    private val twitchEmoteFiles = TwitchEmoteFiles(context.cacheDir.resolve("twitch-emotes"))
    private val twitchBadgeFiles = TwitchBadgeFiles(context.cacheDir.resolve("twitch-badges"))
    private val cheermoteFiles = CheermoteFiles(context.cacheDir.resolve("cheermotes"))
    val emotes = EmoteRepository(
        helix,
        thirdParty,
        trouble,
        providersOn = { settings.settings.value.emoteProvidersOn },
        awaitSettings = { settings.stored() },
        files = emoteListFiles,
        twitchFiles = twitchEmoteFiles,
        sevenTvSetApi = sevenTvApi,
        onFfzRoom = { channelId, room -> badges.ffzRoom(channelId, room) },
    )
    val emoji = EmojiRepository(context)
    val badges = BadgeRepository(
        helix, thirdParty, ChatterApi(http),
        supporterTitle = { context.getString(R.string.badge_supporter) },
        contributorTitle = { context.getString(R.string.badge_contributor) },
        trouble = trouble,
        ffzRoomsOn = { settings.stored().let { BadgeProvider.Ffz in it.badgeProviders && it.ffzChannelBadges } },
        ffzRoomFromEmotes = { EmoteProvider.Ffz in settings.stored().emoteProvidersOn },
        cosmeticsFile = SevenTvCosmeticsFile(context.cacheDir.resolve("seventv-names.json.gz")),
        twitchFiles = twitchBadgeFiles,
        online = ::internetConfirmed,
        switchedOn = { settings.stored().badgeProviders },
    )
    private val cheermotes = CheermoteRepository(helix, trouble, cheermoteFiles)
    val channels = ChannelRepository(channelStore, helix, scope)
    val blocked = BlockedUsersRepository(
        helix,
        scope,
        BlockListFiles(context.filesDir.resolve("blocked-users")),
        mayKeep = { it == auth.account?.userId && it !in auth.removed.value },
    )
    val nicknames = NicknameRepository(nicknameStore, scope)
    val notes = NoteRepository(nicknameStore, scope)
    val saved = SavedMessages(savedStore, scope)
    val hiddenEmotes = HiddenEmoteRepository(settingsStore, scope)
    val hiddenBadges = HiddenBadgeRepository(settingsStore, scope)
    /** The active account's user id; null for a guest or nobody. */
    private val activeUserId: StateFlow<String?> =
        auth.state.map { (it as? AuthState.LoggedIn)?.account?.userId }.stateIn(scope, SharingStarted.Eagerly, null)
    val inbox = MentionInboxRepository(inboxStore, activeUserId, scope) { chat.windows.anyVisible }
    val missedMentions = MissedMentions(activeUserId, scope)
    val whisperInbox = WhisperInboxRepository(WhisperFiles(context.filesDir.resolve("whispers"), unsaved), inboxStore, activeUserId, auth.knownUserIds, scope)
    val sevenTvEditing = SevenTvEditing(
        authStore,
        sevenTvApi,
        activeUserId,
        isActive = { it == auth.account?.userId && it !in auth.removed.value },
        channelId = { chat.rooms.id(it) },
        loadedNames = emotes::sevenTvNames,
        scope = scope,
    )
    val channelSettings = ChannelSettings(helix, { auth.account }, sevenTvEditing)
    val channelAbout = ChannelAboutSource(helix)
    val rules = RuleRepository(ruleStore, scope)
    val stats = StatsRepository(statsStore, scope)
    val backgroundHealth = BackgroundHealth(context, healthStore, scope)
    val backup = BackupManager(settings, rules, nicknames, notes, saved, hiddenEmotes, hiddenBadges, channels, scope)
    val changelog = ChangelogRepository(context, settings, BuildConfig.VERSION_NAME, scope)
    /** True while Chatter saves data; see [DataSaving]. */
    val dataSaving = DataSaving(context, settings.settings.map { it.mobileData }, scope)
    val userPictures = UserPictures({ logins -> helix.users(logins).associate { it.login.lowercase() to it.profileImageUrl } }, scope)
    val updates = UpdateRepository(http, settings, BuildConfig.VERSION_NAME, BuildConfig.UPDATE_CHECK, dataSaving::activeWith, scope)
    val playUpdates = PlayUpdateRepository(
        // Checked here, so R8 leaves Play's library out of the APK for GitHub.
        if (BuildConfig.PLAY_UPDATES) context::newerVersionOnPlay else null,
        settings,
        BuildConfig.VERSION_CODE,
        dataSaving::activeWith,
        scope,
    )
    // Only called once connected, when [chat] exists.
    val irc: IrcConnection = IrcConnection(socketHttp, scope, situation = ::situation) { chat.priority(it) }
    private val connector = ChatConnector(irc, auth.state)
    // Nothing sends before the container is built, so [chat] exists by then.
    val whisperSender = WhisperSender(context, helix, auth) { sent ->
        chat.showSentWhisper(sent)
        whisperInbox.addSent(sent)
    }
    val whisperOutbox = WhisperOutbox(scope) { whisperSender.send(it.login, it.userId, it.text, it.owner, it.id, it.timestamp) }
    private val chatters = ChatterRegistry()
    private val sevenTvPresence = SevenTvPresence(sevenTvApi, scope, allowed = { userId ->
        // Checked after reading: an account switch while reading leaves the previous account's answer behind.
        settings.ownSevenTvStyleAllowed(userId) && auth.account?.userId == userId
    })
    private val eventSub = EventSubClient(socketHttp, { owner -> helix.onlyWhile { auth.account?.userId == owner } }, scope)
    private val chatNotices = AppChatNotices(context)

    val chat: ChatRepository = ChatRepository(
        context, irc, MessageBuilder(emotes, badges, chatters, cheermotes, ::emoteOptions), emotes, badges, cheermotes, channels,
        thirdParty, helix, auth,
        CommandExecutor(context, helix, auth, whisperSender, blocked), chatNotices, chatNotices, chatNotices, chatters, blocked, stats,
        rules.rules, settings.settings, eventSub.events, scope,
        onWrote = sevenTvPresence::wrote,
        onAnsweredElsewhere = { channel -> notifier.clearAnswered(channel) },
        storedWhispers = { whisperInbox.whispers.value },
        awaitSettings = { settings.stored() },
        nicknames = nicknames::stored,
    )
    val channelSorting = ChannelSorting(
        channels,
        settings.settings.map { it.channelOrder },
        chat.channelsWithNews,
        chat.unreadMentions,
        chat.activePage,
        scope,
    )
    private val eventSubFeeds = EventSubFeeds(
        eventSub,
        auth,
        chat.rooms,
        chat.windows,
        chat::priority,
        // Only a disconnect sets it: a lost connection that is being retried still counts as open.
        chatOpen = irc.state.map { it != ConnectionState.Disconnected }.distinctUntilChanged(),
        page = chat.activePage,
        scope,
    )

    val notificationAnswers = NotificationAnswers(scope)

    val deliveredSends = DeliveredSends(healthStore)
    internal val bubbleDrafts = BubbleDrafts()

    /** Messages the user planned to send later. */
    val scheduled = ScheduledMessages(
        PreferencesScheduledStore(scheduledStore),
        scope,
        ::sendScheduled,
        ScheduledSendAlarm(context)::set,
    )

    /** Planned messages that did not go out, except those of accounts no longer on the phone, which nobody can act on. */
    val scheduledFailures: Flow<ScheduledMessage> = scheduled.failures.filter { message ->
        // Right after the start one can fail before the accounts are read.
        auth.state.first { it != AuthState.Loading }
        message.account in auth.knownUserIds.value
    }

    // One disk cache for both loaders; two caches on one directory would corrupt it.
    private val diskCache by lazy {
        DiskCache.Builder()
            .directory(context.cacheDir.resolve("images"))
            .maxSizeBytes(IMAGE_CACHE_BYTES)
            .build()
    }

    val storage = StorageUsage(
        context, { diskCache }, imageUploader, http.cache,
        AllKeptLists(listOf(emoteListFiles, twitchEmoteFiles, twitchBadgeFiles, cheermoteFiles)), botCommands, badges, whisperInbox::size, uploadHistory::size,
    ) {
        sevenTvEvents.startOver(badges::forgetCosmetics)
    }

    private fun emoteOptions() = settings.settings.value.let {
        EmoteOptions(
            enabled = it.emotesEnabled,
            zeroWidth = it.zeroWidthEmotes,
            showUnlisted = it.showUnlisted7tv,
            providers = it.emoteProviders,
            globalsOff = it.globalEmotesOff,
            ffzEffects = it.ffzEffects,
        )
    }

    private val sevenTvEvents = SevenTvEventClient(socketHttp, scope, situation = ::situation)
    private val sevenTvLive = SevenTvLiveUpdates(context, sevenTvEvents, emotes, badges, chat, auth.state, settings.settings, { settings.stored() }, scope)

    val imageLoader: ImageLoader = imageLoader(animated = true)
    private val staticImageLoaderOnce = lazy { imageLoader(animated = false) }
    /**
     * For animated emotes turned off: loads their still files, see [StillFiles], and decodes the
     * first frame only. Lazy, since it has its own memory cache and is rarely needed.
     */
    val staticImageLoader: ImageLoader by staticImageLoaderOnce

    /** For the developer page; built when it is first opened. */
    val debugStats by lazy {
        DebugStats(
            context, irc, chat, channels, emotes, auth, storage, http, imageLoader,
            staticImages = { staticImageLoaderOnce.takeIf { it.isInitialized() }?.value },
            crashLog, powerSaveMode, dataSaving.active, backgroundHealth.restrictions,
        )
    }

    // Needs the image loader: mention notifications use the channel avatar as icon.
    private val channelIcons = ChannelIcons(context, channels, imageLoader)
    val notifier = ChatNotifier(
        context,
        channels,
        helix,
        settings.settings,
        channelIcons,
        dataSaving.active,
        nicknames::nicknameOf,
        whisperInbox::whispersWith,
        { auth.account?.userId },
        scope,
    )
    val appIcons = AppIconSwitcher(
        LauncherIcon.of(context),
        settings,
        chat.windows.appVisible,
        hasUnfinished = { withContext(Dispatchers.Main) { chat.windows.hasUnfinished() } },
        scope,
    )
    private val shortcuts = ChannelShortcuts(
        context,
        channels.identities,
        auth.state.map { it is AuthState.LoggedIn }.distinctUntilChanged(),
        appIcons.current,
        channelIcons,
        scope,
    )
    val liveAlerts = LiveAlerts(
        helix,
        auth,
        channels,
        settings.liveNotifications,
        chat.windows.anyVisible,
        notifier,
        scope,
        connected = irc.state.map { it == ConnectionState.Connected },
        wakeUps = irc.pings,
    )

    /** What each account loads, and what goes with it; see [AccountLifecycle]. */
    private val accountData = object : AccountBound {
        override fun leave() {
            emotes.clearAccountEmotes()
            blocked.clear()
            notifier.clearConversations()
        }

        override fun enter(userId: String?, loads: CoroutineScope) {
            chat.resync()
            loads.launch { emotes.loadGlobal() }
            loads.launch { badges.retryMissing() }
            if (userId != null) loads.launch { channels.refreshUsers(channels.currentChannels()) }
        }

        override fun loadFor(userId: String, loads: CoroutineScope) {
            loads.launch { emotes.loadTwitchUserEmotes(userId) }
            loads.launch { blocked.load(userId) }
        }

        override fun loggedOut() {
            chat.reset()
            emotes.clear()
            // Nobody is left whose emotes they are.
            emotes.forgetTwitchUserEmotes(userIds = null)
            blocked.clear()
            notifier.clearConversations()
        }

        override suspend fun forget(userIds: Set<String>) {
            emotes.forgetTwitchUserEmotes(userIds)
            blocked.forget(userIds)
            inbox.forget(userIds)
            whisperInbox.forget(userIds)
            whisperOutbox.forget(userIds)
            scheduled.forget(userIds)
            notifier.forgetWhisperShortcuts(userIds)
            sevenTvEditing.forget(userIds)
            settings.forgetOwnSevenTvStyle(userIds)
        }
    }

    /** Logins, logouts, account switches and token renewals, for everything bound to an account. */
    internal val accountLifecycle = AccountLifecycle(auth, connector, irc.state, accountData, scope)

    /** Gemini Nano, for the catch-up summary (beta). */
    val onDeviceModel = OnDeviceModel(context, wanted = { settings.settings.value.catchUpSummary })
    private val assistantAccess = AssistantAccess(context)

    private val _powerSaveMode = MutableStateFlow(false)
    /** True while Android's battery saver is on. */
    val powerSaveMode: StateFlow<Boolean> = _powerSaveMode

    /** One for all chats, as they all draw on the same phone. */
    val glideWatch = GlideWatch()

    fun start() {
        // After the log file is read, which its worker does first: a hang keeps the log before it.
        scope.launch(Dispatchers.IO) {
            try {
                EarlierExits(context.getSystemService(ActivityManager::class.java), crashLog, context.filesDir.resolve("crashes/exits-seen")).check()
            } finally {
                earlierExitsRead.complete(Unit)
            }
        }
        notifier.createChannels()
        chat.start()
        stats.start(chat.windows.anyVisible)
        backgroundHealth.start()
        changelog.start()
        scope.launch { settings.decideOnboarding(firstStart) }
        // Read for every message, so mirrored onto the repository.
        scope.launch {
            settings.settings.collect {
                badges.enabled = it.badgeProviders
                badges.ffzChannelBadges = it.ffzChannelBadges
            }
        }
        // A provider switched on is loaded now; one switched off is no longer waited for.
        scope.launch {
            settings.settings.map { it.emoteProvidersOn }.distinctUntilChanged().drop(1).collect { emotes.retryMissing() }
        }
        scope.launch {
            settings.settings.map { it.badgeProviders }.distinctUntilChanged().drop(1).collect { badges.loadSwitchedOn() }
        }
        // Only once the beta is on; until then ML Kit is not touched at all.
        scope.launch {
            settings.settings.map { it.catchUpSummary }.distinctUntilChanged().filter { it }.collect { onDeviceModel.prepare() }
        }
        scope.launch {
            settings.settings.map { it.assistantActions && BuildConfig.ASSISTANT_ACCESS }.distinctUntilChanged()
                .collect { assistantAccess.allow(it) }
        }
        scheduled.start()
        scope.launch {
            chat.windows.anyVisible.collect { AppLog.i("App", if (it) "On screen" else "In the background") }
        }
        scope.launch {
            // Not the class names, which R8 changes in a release.
            auth.state.map {
                when (it) {
                    AuthState.Loading -> "being read"
                    AuthState.LoggedOut -> "none"
                    AuthState.Guest -> "guest"
                    is AuthState.LoggedIn -> "logged in"
                }
            }.distinctUntilChanged().collect { AppLog.i("Auth", "Account: $it") }
        }
        scope.launch {
            var before: Settings? = null
            settings.settings.collect { now ->
                before?.let { old -> AppWatch.changes(old, now).forEach { AppLog.i("Settings", it) } }
                before = now
            }
        }
        scope.launch { chat.refused.collect(scheduled::onRefused) }
        // Kept across starts, so the first emote picker after one opens as high as the keyboard.
        scope.launch {
            KeyboardHeight.restore(settings.keyboardHeights.first())
            snapshotFlow { KeyboardHeight.upright to KeyboardHeight.sideways }
                .drop(1)
                .collect { (upright, sideways) -> settings.setKeyboardHeights(upright, sideways) }
        }
        // Back from making room, or about to be ended by Android.
        scope.launch { chat.windows.anyVisible.collect { unsaved.retry() } }
        scope.launch(Dispatchers.Main) {
            var toldAt: Long? = null
            unsaved.failures.collect {
                val now = SystemClock.elapsedRealtime()
                // Every change fails until there is room again, also those the app makes by itself.
                if (!chat.windows.anyVisible.value || toldAt?.let { now - it < NOT_SAVED_TOLD_EVERY_MS } == true) return@collect
                toldAt = now
                // A toast, as it shows over every screen: the settings have no place for messages.
                Toast.makeText(context, R.string.error_not_saved, Toast.LENGTH_LONG).show()
            }
        }
        // The wait may have stood still while the phone slept.
        scope.launch { chat.windows.anyVisible.collect { if (it) scheduled.wakeUp() } }
        // With Chatter open the input shows it; in the background only a notification can.
        scope.launch {
            scheduledFailures.collect { if (!chat.windows.anyVisible.value) notifier.showScheduledFailed(it.channel) }
        }
        scope.launch {
            withContext(Dispatchers.IO) { badges.restoreCosmetics() }
            sevenTvLive.start()
        }
        eventSubFeeds.start()
        shortcuts.start()
        appIcons.start()
        scope.launch { appIcons.current.filterNotNull().drop(1).collect { notifier.launcherIconChanged() } }
        liveAlerts.start()
        // One notification channel per Twitch channel, so each can have its own sound.
        scope.launch { channels.identities.collect { notifier.syncChannels(it) } }
        // A removed channel takes its bots' command lists along. Only removals count, so the empty
        // list before the channels are read cannot delete anything.
        scope.launch {
            var before = emptySet<String>()
            channels.channels.collect { list ->
                val now = list.toSet()
                (before - now).forEach { botCommands.forgetChannel(it) }
                before = now
            }
        }
        scope.launch { chat.inboxChanges.collect(::applyToInbox) }
        // A whisper already names its account; the active one may have changed since it arrived.
        scope.launch {
            chat.whispers.collect { (whisper, emotesOnly, announce) ->
                if (emotesOnly) {
                    whisperInbox.addEmotes(whisper)
                } else {
                    AppLog.d("Chat", "Whisper arrived")
                    whisperInbox.add(whisper, announce)
                }
            }
        }
        // Side by side: the login decides when the chat can show and connect, and the chat waits
        // for the cached channel ids itself.
        scope.launch { channels.loadCache() }
        scope.launch {
            auth.restore()
            DevLogin.logInIfWaiting(context.filesDir, auth)
        }
        accountLifecycle.start()
        // The user did not ask for this. Without a word the app would go quiet, or write as the
        // other account.
        scope.launch {
            auth.loginEnded.collect { ended ->
                val active = auth.account
                when {
                    active == null -> {
                        notifier.clearLoginEnded()
                        notifier.notifyNotListening(R.string.notif_not_listening_login)
                    }
                    // In the app LoginEndedSheet says it.
                    !chat.windows.appVisible.value -> notifier.notifyLoginEnded(ended.name, active.name)
                }
            }
        }
        scope.launch {
            auth.ended.map { list -> list.any { !it.seen } }.distinctUntilChanged().drop(1).filter { !it }
                .collect { notifier.clearLoginEnded() }
        }
        scope.launch {
            // Before, there would seem to be nothing to remind of, and the notification from before the start would go.
            auth.state.first { it != AuthState.Loading }
            LoginEndingReminder(
                keep = notifier::keepLoginEnding,
                notify = { notifier.notifyLoginEnding(it.userId, it.name, it.expiresAt) },
                markNotified = auth::markEndingNotified,
            ).watch(LoginTimes.endingSoon(auth.accounts), chat.windows.appVisible)
        }
        // Connected means the network is back, even one Android never confirms. What failed without
        // it is fetched now instead of when the app is next opened.
        scope.launch {
            irc.state.collect {
                if (it != ConnectionState.Connected) return@collect
                launch { badges.retryMissing() }
                launch { channels.retryMissing() }
                emotes.networkIsBack()
                // In the background they wait until the app is opened, below.
                if (chat.windows.anyVisible.value) {
                    launch { emotes.retryMissing() }
                    launch { refreshOwnTwitchEmotes() }
                }
            }
        }
        scope.launch { irc.watchWhile(chat.windows.anyVisible) }
        // EventSub can die alone. Twitch's PING in the chat keeps waking the phone then.
        scope.launch { irc.pings.collect { eventSub.checkOverdue() } }
        // Lists that failed at start are retried when the app comes back; without the global set
        // there are no badges at all. Loaded data is left alone.
        scope.launch {
            chat.windows.anyVisible.collect { visible ->
                // Android may end the process any time after the app leaves the screen.
                if (!visible) {
                    inbox.saveNow()
                    whisperInbox.saveNow()
                }
                // The global set comes from Helix, which needs a login.
                if (visible && auth.account != null) {
                    // On its own: with twenty requests and more it would hold up the saving above.
                    launch { refreshOwnTwitchEmotes() }
                    launch { channels.retryMissing() }
                    badges.retryMissing()
                    cheermotes.retryMissing()
                    emotes.retryMissing()
                }
            }
        }
        // Emotes are retried with a growing interval, since a provider that is down usually returns
        // within the hour. Only while the chat is on screen: a message looks its emotes up when it
        // is first drawn, and coming back retries at once (above).
        scope.launch {
            combine(emotes.waitingForProvider, chat.windows.anyVisible) { waiting, visible -> waiting && visible }
                .distinctUntilChanged()
                .collectLatest { retrying ->
                    if (!retrying) return@collectLatest
                    var wait = EMOTE_RETRY_FIRST_MS
                    while (true) {
                        delay(wait)
                        emotes.retryMissing()
                        wait = (wait * 2).coerceAtMost(EMOTE_RETRY_MAX_MS)
                    }
                }
        }
        scope.launch { chat.windows.onceHiddenFor(PICTURES_KEPT_HIDDEN_MS, ::forgetPictures) }
        registerNetworkCallback()
        watchPowerSaveMode()
        watchPhoneState()
    }

    /** A change belongs to the account it was matched for, which may no longer be the active one. */
    private suspend fun applyToInbox(change: InboxChange) {
        when (change) {
            is MentionEvent -> keepMention(change)
            is MentionCopy -> keepCopy(change)
            is AnsweredElsewhere -> inbox.markChannelRead(change.channel, change.owner)
        }
    }

    private suspend fun keepMention(m: MentionEvent) {
        AppLog.d("Chat", "Mention in ${AppLog.channel(m.item.channel)}${if (m.seen) ", seen on screen" else ""}")
        // Guests have no inbox, nor has an account removed while the mention was on its way.
        m.owner?.takeIf { it in auth.knownUserIds.value }?.let { inbox.add(m.item, read = m.seen, account = it) }
        addMissed(m.item, m.seen, m.owner)
    }

    private suspend fun keepCopy(copy: MentionCopy) {
        copy.owner?.let { inbox.addCopy(copy.item, read = copy.seen, account = it) }
        addMissed(copy.item, copy.seen, copy.owner)
    }

    private fun addMissed(item: ChatItem, seen: Boolean, owner: String?) {
        // The rest are found unread in the inbox when their chat is opened, except a guest's. After
        // the inbox has it, or one whose chat opens right now would be missed by both.
        if (owner == null || seen || chat.windows.isWatching(item.channel)) missedMentions.add(listOf(item.mentionKey), owner)
    }

    private suspend fun refreshOwnTwitchEmotes() {
        val account = auth.account ?: return
        // Without the permission every request fails; a new login brings it.
        if (TwitchScopes.allows(account.scopes, "user:read:emotes")) emotes.refreshTwitchUserEmotes(account.userId)
    }

    /**
     * Frees decoded pictures, which would otherwise be held all night: Android sends no trim signal
     * while the chat service runs. What the chat still shows stays with its messages.
     */
    private suspend fun forgetPictures() = withContext(Dispatchers.Main) {
        SharedEmotes.clear()
        PaintImages.clear()
        listOfNotNull(imageLoader, staticImageLoaderOnce.takeIf { it.isInitialized() }?.value)
            .forEach { it.memoryCache?.trimToSize(PICTURE_BYTES_KEPT_HIDDEN) }
    }

    /** Opens the chat connection for an account or a guest, also after the user closed it. Safe to call repeatedly. */
    fun connect() = connector.connect()

    /**
     * Sends a reply typed into a notification and says what became of it, as nobody looks at the
     * chat. The broadcast may have started the process, so login, connection and Twitch's answer
     * together get up to [maxWaitMs].
     */
    suspend fun sendFromNotification(
        account: String?,
        channel: String,
        text: String,
        maxWaitMs: Long = NotificationAnswers.MAX_WAIT_MS,
    ): TwitchAnswer = connectAs(account, maxWaitMs) { leftMs -> chat.sendAndHearBack(channel, text, account, leftMs) } ?: TwitchAnswer.Refused

    /**
     * Sends a planned message as the account that planned it. The alarm may have started the
     * process, so login and connection together get up to [maxWaitMs], like in [sendFromNotification].
     */
    private suspend fun sendScheduled(message: ScheduledMessage, maxWaitMs: Long): SendResult =
        connectAs(message.account, maxWaitMs) { leftMs ->
            chat.sendOnceConnected(
                message.channel,
                message.text,
                message.reply?.toItem(),
                sendId = message.id,
                account = message.account,
                maxWaitMs = leftMs,
            )
        } ?: SendResult.NotConnected

    /** Connects and runs [send] with what is left of [maxWaitMs] after the login; null without if [account] is not the active one. */
    private suspend fun <T> connectAs(account: String?, maxWaitMs: Long, send: suspend (leftMs: Long) -> T): T? {
        val loginTook = measureTime {
            withTimeoutOrNull(maxWaitMs) { auth.state.first { it != AuthState.Loading } }
        }.inWholeMilliseconds
        if (account == null || auth.account?.userId != account) return null
        connect()
        return send((maxWaitMs - loginTook).coerceAtLeast(0))
    }

    /**
     * Sends a whisper typed into a notification. The stored login and Twitch's answer together get
     * up to [maxWaitMs]: a dead network can hold up a request for much longer. The whisper is kept
     * under [id] once Twitch accepts it, which can be after this returned.
     */
    suspend fun whisperFromNotification(
        account: String?,
        login: String,
        userId: String?,
        text: String,
        id: String,
        maxWaitMs: Long,
    ): WhisperResult {
        val notConnected = whisperNotSent(R.string.error_not_connected)
        return scope.sendWithin(maxWaitMs, notSent = notConnected, onItsWay = whisperNotSent(R.string.chat_not_confirmed)) { departure ->
            when {
                auth.state.first { it != AuthState.Loading } !is AuthState.LoggedIn -> notConnected
                // A whisper sent as another account would reveal that account to a stranger.
                auth.account?.userId != account -> whisperNotSent(R.string.notif_reply_other_account)
                else -> whisperSender.send(login, userId, text, account, id, departure = departure)
            }
        }
    }

    private fun whisperNotSent(why: Int) = WhisperResult(sent = false, message = context.getString(why))

    /**
     * What was read in a notification, by [account]. The broadcast may have started the process, which
     * can end again right after it, so this returns once it is saved.
     */
    suspend fun mentionsReadInNotification(account: String, channel: String) {
        val bubbleOpen = withContext(Dispatchers.Main) { bubbleDrafts.isOpen(channel) }
        notifier.clear(channel, unlessBubble = !bubbleOpen).join()
        chat.clearUnreadMentions(channel, account).join()
        inbox.markChannelRead(channel, account)
        inbox.saveNow().join()
    }

    /** Like [mentionsReadInNotification], for the whispers [account] got from [partner], the newest shown at [upTo]. */
    suspend fun whispersReadInNotification(account: String, partner: WhisperPartner, upTo: Long) {
        whisperInbox.markReadWith(account, partner, upTo)
        notifier.clearWhispersWith(account, partner)
        whisperInbox.saveNow().join()
    }

    /** Like [connect], but leaves the connection closed when the user closed it. */
    fun connectUnlessClosedByUser() = connector.connectUnlessClosedByUser()

    fun disconnect() = connector.disconnect()

    /** For when the phone wakes up: does what came due in Twitch's connections while it slept. */
    fun checkOverdueConnections() {
        irc.checkOverdue()
        eventSub.checkOverdue()
    }

    /** Closes the chat connection until the app, a reply or a planned message opens it again. */
    fun closeByUser() = connector.closeByUser()

    /** Each build asks only where it came from, GitHub or Google Play. */
    fun checkForUpdate() {
        updates.checkIfDue()
        playUpdates.checkIfDue()
    }

    private fun situation(): String = AppWatch.situation(context, appVisible = chat.windows.anyVisible.value)

    /** Screen, Doze and charging explain most connections that end while the phone lies still. */
    private fun watchPhoneState() {
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val power = this@AppContainer.context.getSystemService(PowerManager::class.java)
                    val what = when (intent?.action) {
                        Intent.ACTION_SCREEN_ON -> "Screen on"
                        Intent.ACTION_SCREEN_OFF -> "Screen off"
                        PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> if (power.isDeviceIdleMode) "Phone dozing (Doze)" else "Phone awake from Doze"
                        Intent.ACTION_POWER_CONNECTED -> "Charging"
                        Intent.ACTION_POWER_DISCONNECTED -> "Not charging"
                        else -> return
                    }
                    AppLog.i("Power", what)
                }
            },
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun watchPowerSaveMode() {
        val power = context.getSystemService(PowerManager::class.java)
        _powerSaveMode.value = power.isPowerSaveMode
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    AppLog.i("Power", "Battery saver ${if (power.isPowerSaveMode) "on" else "off"}")
                    _powerSaveMode.value = power.isPowerSaveMode
                }
            },
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
        )
    }

    /** Whether Android checked that the current network reaches the internet, not just that there is one. */
    private fun internetConfirmed(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun registerNetworkCallback() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        var lastNetwork: String? = null
        fun logNetwork(caps: NetworkCapabilities?) {
            val now = AppWatch.network(caps)
            if (now != lastNetwork) AppLog.i("Network", now)
            lastNetwork = now
        }
        /** Tells the chat whether there is a network and whether it reaches the internet. */
        fun tellChat(network: Network?, caps: NetworkCapabilities? = network?.let { cm.getNetworkCapabilities(it) }) {
            logNetwork(caps)
            // First: the chat asks for its missed messages as soon as it is back.
            connectionsPerNetwork.setNetwork(network?.networkHandle)
            irc.setNetwork(network?.networkHandle, validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            sevenTvEvents.setNetwork(network?.networkHandle)
            eventSub.setNetwork(network?.networkHandle)
        }
        tellChat(cm.activeNetwork)
        val loss = NetworkLoss(scope) {
            tellChat(null)
            dataSaving.networkChanged()
        }
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                loss.available()
                tellChat(network)
            }
            override fun onLost(network: Network) = loss.lost()
            // Validation, metering or hotspot state changed.
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                tellChat(network, caps)
                dataSaving.networkChanged()
                PictureWaits.setNetwork(network.networkHandle, reachesInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            }
        })
    }

    private companion object {
        /** Long enough for a look at another app and back. */
        const val PICTURES_KEPT_HIDDEN_MS = 60_000L

        /** Holds the badges, which nearly every message shows, but not many linked pictures. */
        const val PICTURE_BYTES_KEPT_HIDDEN = 4L * 1024 * 1024

        /** First retry delay for an unreachable provider, and the ceiling it doubles up to. */
        const val EMOTE_RETRY_FIRST_MS = 30_000L
        const val EMOTE_RETRY_MAX_MS = 5 * 60_000L

        /** How long after saying that nothing can be saved it is not said again. */
        const val NOT_SAVED_TOLD_EVERY_MS = 60_000L

        /** Enough for the emote and badge lists of many channels. */
        const val HTTP_CACHE_BYTES = 10L * 1024 * 1024

        /**
         * Emotes, badges and avatars of a busy evening fit with room to spare; beyond that it fills
         * with pictures linked in chat that are seldom shown twice.
         */
        const val IMAGE_CACHE_BYTES = 50L * 1024 * 1024

        /** Far above any emote; a long GIF linked in chat can come close. */
        const val MAX_IMAGE_BYTES = 16L * 1024 * 1024

        /**
         * Longest side of any decoded picture, 16 MB at most; Coil's own limit is 4096. Nothing in
         * the app is shown larger.
         */
        const val MAX_IMAGE_SIDE = 2048
    }

    private fun imageLoader(animated: Boolean): ImageLoader {
        val memory by lazy { MemoryCache.Builder().maxSizePercent(context, if (animated) 0.15 else 0.05).build() }
        return ImageLoader.Builder(context)
            // coil-gif registers its animated decoder through the ServiceLoader, which would put it
            // into the static loader too.
            .serviceLoaderEnabled(false)
            .components {
                add(PictureMemoryLimit(pictureMemory))
                add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp }))
                if (animated) add(AnimatedImageDecoder.Factory()) else add(StillFiles({ memory }, { diskCache }))
            }
            .maxBitmapSize(Size(MAX_IMAGE_SIDE, MAX_IMAGE_SIDE))
            .memoryCache { memory }
            .diskCache { diskCache }
            .build()
    }
}
