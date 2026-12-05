package me.lesh.chatter.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.upload.PresetUploader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ThemeMode { System, Light, Dark }

/** The time format in front of a message, or [Off]. */
enum class TimestampFormat(val pattern: String?) {
    Off(null),
    Short("HH:mm"),
    Seconds("HH:mm:ss"),
    Milliseconds("HH:mm:ss.SSS"),
    Twelve("h:mm a"),
}

/**
 * Behaviour on metered networks. [SaveData] does for Chatter what Android's Data Saver does for the
 * whole phone.
 */
enum class MobileData { Normal, SaveData }

/** How tall the picture on a post card may get. */
enum class PostPictureSize { Small, Medium, Large }

/** Lines of a post's text on its card; the highest step shows all of it. */
object PostTextLines {
    const val NONE = 0
    const val ALL = 11
    const val DEFAULT = 6
    val RANGE = NONE..ALL
}

/** What the cards of one site show, and how. */
@Serializable
data class PostCardSettings(
    val avatar: Boolean = true,
    val date: Boolean = true,
    val media: Boolean = true,
    val counts: Boolean = true,
    /** See [PostTextLines]. */
    val textLines: Int = PostTextLines.DEFAULT,
    val pictureSize: PostPictureSize = PostPictureSize.Medium,
    /** The picture on the left and the text beside it. */
    val compact: Boolean = false,
) {
    companion object {
        /** A video's still beside its title is how YouTube and Twitch list them; posts keep their big picture. */
        fun default(site: PostSite) = PostCardSettings(compact = site.videos)

        val DEFAULTS: Map<PostSite, PostCardSettings> = PostSite.entries.associateWith(::default)
    }
}

/** A backup may list only some sites; the others get their defaults. */
fun Settings.postCard(site: PostSite): PostCardSettings = postCards[site] ?: PostCardSettings.default(site)

/** Height of a chat line, as a multiple of the text size. */
enum class LineSpacing(val factor: Float) { Compact(1.2f), Normal(1.45f), Roomy(1.75f) }

/** How a chatter's name is shown; see [me.lesh.chatter.chat.chatterName]. */
enum class NameStyle { DisplayName, Login, OtherScripts, Both }

/** How tall emotes are drawn in a message. */
enum class EmoteSize { Normal, Large }

/** What tapping a message or its name does. Holding always opens the user card. */
enum class TapAction { Reply, UserCard, Mention, Nothing }

/** How a deleted message is shown. [TextReplaced] leaves its author and says that it was deleted. */
enum class DeletedMessages { StruckThrough, GrayedOut, TextReplaced, Hidden }

/** Messages Twitch draws in a way of their own, each shown that way only while turned on. */
enum class SpecialMessage { GiantEmote, Highlighted, Effect, Reward, WatchStreak, FirstMessage }

/**
 * Serialized only into a [SettingsBackup]. A set that starts with everything on goes in as an
 * [OffList] there, so a value added later starts on after restoring an older backup too.
 */
@Serializable
data class Settings(
    val fontSize: Float = 14f,
    val lineSpacing: LineSpacing = LineSpacing.Normal,
    val emoteSize: EmoteSize = EmoteSize.Normal,
    val timestamps: TimestampFormat = TimestampFormat.Short,
    val nameStyle: NameStyle = NameStyle.OtherScripts,
    val messageLimit: Int = 500,
    val mentionKeywords: List<String> = emptyList(),
    /** Messages containing one of these words are hidden. */
    val muteKeywords: List<String> = emptyList(),
    val animatedEmotes: Boolean = true,
    /** Fewer frames per second for animated emotes once the chat has been idle for a while. */
    val slowIdleEmotes: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.System,
    /** Material You colors from the wallpaper instead of Twitch purple. */
    val dynamicColor: Boolean = true,
    /** Black instead of dark grey behind the chat, for OLED screens. Dark theme only. */
    val pureBlack: Boolean = false,
    /** Different background on every other message. */
    val alternateBackground: Boolean = false,
    /** A thin line under every message. */
    val messageDividers: Boolean = false,
    /** Mention highlight: [HIGHLIGHT_DEFAULT] (red), [HIGHLIGHT_ACCENT] (theme color) or an ARGB color. */
    val highlightColor: Int = HIGHLIGHT_DEFAULT,
    /** Load recent messages from the recent-messages service when joining a channel. */
    val loadHistory: Boolean = true,
    /** Animate new messages into view instead of jumping. */
    val smoothScrolling: Boolean = true,
    val emotesEnabled: Boolean = true,
    /** Draw zero-width emotes on top of the previous emote; off shows them next to it. */
    val zeroWidthEmotes: Boolean = true,
    val showUnlisted7tv: Boolean = false,
    /** Live 7TV emote changes as notices in the chat. */
    val sevenTvEvents: Boolean = true,
    /** Names drawn with the gradient or picture their owner picked on 7TV. */
    val sevenTvPaints: Boolean = true,
    /** Others see the user's 7TV badge and paint; see [me.lesh.chatter.emotes.SevenTvPresence]. */
    val ownSevenTvStyleForOthers: Boolean = true,
    /** Mods and VIPs wear the badge their channel picked on FFZ instead of Twitch's. */
    val ffzChannelBadges: Boolean = true,
    /** FFZ's effect emotes change the emote before them; see [me.lesh.chatter.emotes.FfzEffects]. */
    val ffzEffects: Boolean = true,
    /** Avatars of channels with unread messages in the title bar. */
    val unreadInTitleBar: Boolean = true,
    /** Every channel as a tab in the title bar instead of a menu. */
    val channelTabs: Boolean = true,
    /** No send bar: for reading a chat without writing in it, like a streamer watching their own. */
    val readOnly: Boolean = false,
    /** Suggest emotes while typing. */
    val emoteSuggestions: Boolean = true,
    /** Suggest recent chatters after an "@". */
    val userSuggestions: Boolean = true,
    /** The bots whose commands are suggested while one is typed, like "!discord". */
    @SerialName("botCommandsOff") @Serializable(OffList.Bots::class)
    val botCommands: Set<Bot> = Bot.entries.toSet(),
    /** Put an "@" in front of a suggested name. */
    val mentionWithAt: Boolean = true,
    /** A strip of the build's icon at the left of the input; only offered in Dev and Nightly. */
    val buildStripe: Boolean = true,
    val deletedMessages: DeletedMessages = DeletedMessages.StruckThrough,
    /** Check GitHub daily for a newer version; only in the GitHub APK. */
    val updateCheck: Boolean = true,
    /** Show linked images instead of their URL. */
    val inlineImages: Boolean = true,
    /** The only hosts linked images are loaded from. */
    val imageHosts: List<String> = ImageLinks.DEFAULT_HOSTS,
    /** The id of the upload site pictures go to, unless the send screen picks another for one. */
    val uploader: String = PresetUploader.KappaLol.id,
    /** Take location, camera and time out of a picture before it is uploaded. */
    val removePictureInfo: Boolean = true,
    /** Show the GIFs subs post instead of their title. */
    val showGifs: Boolean = true,
    /** Sites whose links to a post are shown as a card; each post is fetched from that site. */
    val postSites: Set<PostSite> = emptySet(),
    /** Blur the picture of a post marked NSFW until it is tapped. */
    val blurNsfwPosts: Boolean = true,
    /** What the cards of each site show; read through [postCard]. */
    val postCards: Map<PostSite, PostCardSettings> = PostCardSettings.DEFAULTS,
    /** Write links in full instead of shortening them. */
    val fullLinks: Boolean = false,
    /** Open web links over the app as a Custom Tab instead of switching to the browser. */
    val linksInApp: Boolean = true,
    /** With [linksInApp], links to the sites with cards still open in their app when it is installed. */
    val postsInTheirApp: Boolean = true,
    /** With [linksInApp], the tab takes the whole screen instead of a sheet over the chat. */
    val linksFullScreen: Boolean = false,
    /** With [linksInApp], the chat shrinks to the space above the sheet, so its newest lines stay in view. */
    val chatAboveLinks: Boolean = true,
    /** Pictures, GIFs and post cards in the messages of the user card; off leaves them links. */
    val userCardAttachments: Boolean = true,
    /** Leave out linked images, animation and sharp emotes on metered networks. */
    val mobileData: MobileData = MobileData.Normal,
    /** Swiping past the last channel wraps around to the first. */
    val carouselChannels: Boolean = false,
    /** Badge providers shown in front of names. */
    @SerialName("badgeProvidersOff") @Serializable(OffList.Badges::class)
    val badgeProviders: Set<BadgeProvider> = BadgeProvider.entries.toSet(),
    /** Emote providers shown; the others stay text. */
    @SerialName("emoteProvidersOff") @Serializable(OffList.Emotes::class)
    val emoteProviders: Set<EmoteProvider> = EmoteProvider.entries.toSet(),
    /** Providers whose global emotes stay text, while their channel emotes still show. */
    val globalEmotesOff: Set<EmoteProvider> = emptySet(),
    /**
     * Short vibrations for things the user did not trigger: a mention arriving on screen, a held
     * message, a send that failed.
     */
    val haptics: Boolean = true,
    /** Keep the screen awake while the chat is on screen and messages arrive. */
    val keepScreenOn: Boolean = false,
    /** With [keepScreenOn]: also after 10 minutes without a message or touch. */
    val keepScreenOnWhenQuiet: Boolean = false,
    /** Give the app icon a season's look on its days, and the own one back afterwards. */
    val seasonalAppIcons: Boolean = true,
    /** A notification when a channel goes live; which channels is chosen per channel. */
    val liveNotifications: Boolean = true,
    /** Offer mention notifications as a floating chat bubble over other apps. */
    val bubbles: Boolean = false,
    /** Swiping Chatter out of the recent apps ends the connection, and with it mentions. */
    val closeWithApp: Boolean = false,
    /** The sender's Twitch avatar in notifications. */
    val senderAvatars: Boolean = true,
    /** Which special messages are shown the way Twitch shows them; see [SpecialMessage]. */
    @SerialName("specialMessagesOff") @Serializable(OffList.SpecialMessages::class)
    val specialMessages: Set<SpecialMessage> = SpecialMessage.entries.toSet(),
    /** How user-picked name colors are adjusted for readability. */
    val nameColors: NameColorPalette = NameColorPalette.HslLuma,
    /** Tap on a message. */
    val messageTap: TapAction = TapAction.Reply,
    /** Tap on the name in front of a message. */
    val nameTap: TapAction = TapAction.UserCard,
    /**
     * Copy instead of Reply as the first action on the user card, for people who reply by tapping.
     */
    val copyFirst: Boolean = false,
    /** Actions above the tapped message on the user card, so they stay in place however long it is. */
    val userCardButtonsFirst: Boolean = false,
    /**
     * Beta: offer a summary by Gemini Nano of what arrived while away. Off until turned on, since
     * ML Kit reports usage to Google once it is used.
     */
    val catchUpSummary: Boolean = false,
    /**
     * Beta: let Gemini and other assistants list channels and mentions, open a channel and write in
     * one, through Android's AppFunctions. Off until turned on: it writes as the user.
     */
    val assistantActions: Boolean = false,
    /** Beta: a colour of its own for each category in the settings, instead of the theme's one. */
    val colorfulCategories: Boolean = false,
    /** Send the same line again within 30 seconds, which Twitch would refuse; see `RepeatedMessages`. */
    val sendRepeats: Boolean = false,
) {
    /** The emote providers whose lists are loaded: none while emotes are off. */
    val emoteProvidersOn: Set<EmoteProvider> get() = if (emotesEnabled) emoteProviders else emptySet()

    /** Whether the chat has a row for deleted messages, whatever it shows of them. */
    val showDeleted: Boolean get() = deletedMessages != DeletedMessages.Hidden

    companion object {
        // ARGB colors are opaque (0xFF......), so these never clash with one.
        const val HIGHLIGHT_DEFAULT = 0
        const val HIGHLIGHT_ACCENT = 1
    }
}

class SettingsRepository(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) {
    init {
        scope.launch { giveNewImageHosts() }
    }

    private val storedSettings: Flow<Settings> = store.data.map { p ->
        Settings(
            fontSize = p[FONT_SIZE] ?: 14f,
            lineSpacing = p[LINE_SPACING]?.let { v -> LineSpacing.entries.firstOrNull { it.name == v } } ?: LineSpacing.Normal,
            emoteSize = p[EMOTE_SIZE]?.let { v -> EmoteSize.entries.firstOrNull { it.name == v } } ?: EmoteSize.Normal,
            // Falls back to the old on/off switch.
            timestamps = p[TIMESTAMP_FORMAT]?.let { v -> TimestampFormat.entries.firstOrNull { it.name == v } }
                ?: if (p[TIMESTAMPS] == false) TimestampFormat.Off else TimestampFormat.Short,
            nameStyle = p[NAME_STYLE]?.let { v -> NameStyle.entries.firstOrNull { it.name == v } } ?: NameStyle.OtherScripts,
            messageLimit = p[LIMIT] ?: 500,
            mentionKeywords = words(p[KEYWORDS]),
            muteKeywords = words(p[MUTE_KEYWORDS]),
            animatedEmotes = p[ANIMATED] ?: true,
            slowIdleEmotes = p[SLOW_IDLE_EMOTES] ?: true,
            themeMode = p[THEME_MODE]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: ThemeMode.System,
            dynamicColor = p[DYNAMIC_COLOR] ?: true,
            pureBlack = p[PURE_BLACK] ?: false,
            alternateBackground = p[ALTERNATE_BG] ?: false,
            messageDividers = p[MESSAGE_DIVIDERS] ?: false,
            highlightColor = p[HIGHLIGHT_COLOR] ?: Settings.HIGHLIGHT_DEFAULT,
            loadHistory = p[LOAD_HISTORY] ?: true,
            smoothScrolling = p[SMOOTH_SCROLLING] ?: true,
            emotesEnabled = p[EMOTES_ENABLED] ?: true,
            zeroWidthEmotes = p[ZERO_WIDTH] ?: true,
            showUnlisted7tv = p[UNLISTED_7TV] ?: false,
            sevenTvEvents = p[SEVENTV_EVENTS] ?: true,
            sevenTvPaints = p[SEVENTV_PAINTS] ?: true,
            ownSevenTvStyleForOthers = p[OWN_SEVENTV_STYLE_FOR_OTHERS] ?: true,
            ffzChannelBadges = p[FFZ_CHANNEL_BADGES] ?: true,
            ffzEffects = p[FFZ_EFFECTS] ?: true,
            unreadInTitleBar = p[UNREAD_TITLE_BAR] ?: true,
            channelTabs = p[CHANNEL_TABS] ?: true,
            readOnly = p[READ_ONLY] ?: false,
            emoteSuggestions = p[EMOTE_SUGGESTIONS] ?: true,
            userSuggestions = p[USER_SUGGESTIONS] ?: true,
            botCommands = Bot.entries.toSet() - botCommandsOff(p[BOT_COMMANDS_OFF]),
            mentionWithAt = p[MENTION_WITH_AT] ?: true,
            buildStripe = p[BUILD_STRIPE] ?: true,
            // Falls back to the old on/off switch.
            deletedMessages = p[DELETED_MESSAGES]?.let { v -> DeletedMessages.entries.firstOrNull { it.name == v } }
                ?: if (p[SHOW_DELETED] == false) DeletedMessages.Hidden else DeletedMessages.StruckThrough,
            updateCheck = p[UPDATE_CHECK] ?: true,
            inlineImages = p[INLINE_IMAGES] ?: true,
            imageHosts = hosts(p[IMAGE_HOSTS]),
            uploader = p[UPLOADER] ?: PresetUploader.KappaLol.id,
            removePictureInfo = p[REMOVE_PICTURE_INFO] ?: true,
            showGifs = p[SHOW_GIFS] ?: true,
            postSites = postSites(p[POST_SITES]),
            blurNsfwPosts = p[BLUR_NSFW_POSTS] ?: true,
            postCards = PostSite.entries.associateWith { PostCardStore.read(p, it) },
            fullLinks = p[FULL_LINKS] ?: false,
            linksInApp = p[LINKS_IN_APP] ?: true,
            postsInTheirApp = p[POSTS_IN_THEIR_APP] ?: true,
            linksFullScreen = p[LINKS_FULL_SCREEN] ?: false,
            chatAboveLinks = p[CHAT_ABOVE_LINKS] ?: true,
            userCardAttachments = p[USER_CARD_ATTACHMENTS] ?: true,
            mobileData = p[MOBILE_DATA]?.let { v -> MobileData.entries.firstOrNull { it.name == v } } ?: MobileData.Normal,
            carouselChannels = p[CAROUSEL_CHANNELS] ?: false,
            haptics = p[HAPTICS] ?: true,
            keepScreenOn = p[KEEP_SCREEN_ON] ?: false,
            keepScreenOnWhenQuiet = p[KEEP_SCREEN_ON_WHEN_QUIET] ?: false,
            seasonalAppIcons = p[SEASONAL_APP_ICONS] ?: true,
            bubbles = p[BUBBLES] ?: false,
            closeWithApp = p[CLOSE_WITH_APP] ?: false,
            liveNotifications = p[LIVE_NOTIFICATIONS] ?: true,
            senderAvatars = p[SENDER_AVATARS] ?: true,
            specialMessages = SpecialMessage.entries.toSet() - specialMessagesOff(p),
            nameColors = p[NAME_COLORS]?.let { v -> NameColorPalette.entries.firstOrNull { it.name == v } }
                ?: NameColorPalette.HslLuma,
            messageTap = p[MESSAGE_TAP]?.let { v -> TapAction.entries.firstOrNull { it.name == v } } ?: TapAction.Reply,
            copyFirst = p[COPY_FIRST] ?: false,
            userCardButtonsFirst = p[USER_CARD_BUTTONS_FIRST] ?: false,
            catchUpSummary = p[CATCH_UP_SUMMARY] ?: false,
            assistantActions = p[ASSISTANT_ACTIONS] ?: false,
            colorfulCategories = p[COLORFUL_CATEGORIES] ?: false,
            sendRepeats = p[SEND_REPEATS] ?: false,
            nameTap = p[NAME_TAP]?.let { v -> TapAction.entries.firstOrNull { it.name == v } } ?: TapAction.UserCard,
            badgeProviders = badgeProviders(p),
            emoteProviders = emoteProviders(p[EMOTE_PROVIDERS]),
            globalEmotesOff = emoteProviderNames(p[GLOBAL_EMOTES_OFF].orEmpty()),
        )
    }

    val settings: StateFlow<Settings> = storedSettings.stateIn(scope, SharingStarted.Eagerly, Settings())

    /** The settings as stored, where [settings] would still hold the defaults right after the start. */
    suspend fun stored(): Settings = storedSettings.first()

    suspend fun setFontSize(v: Float) = store.edit { it[FONT_SIZE] = v }
    suspend fun setLineSpacing(v: LineSpacing) = store.edit { it[LINE_SPACING] = v.name }
    suspend fun setEmoteSize(v: EmoteSize) = store.edit { it[EMOTE_SIZE] = v.name }
    suspend fun setTimestamps(v: TimestampFormat) = store.edit { it[TIMESTAMP_FORMAT] = v.name }
    suspend fun setNameStyle(v: NameStyle) = store.edit { it[NAME_STYLE] = v.name }
    suspend fun setMessageTap(v: TapAction) = store.edit { it[MESSAGE_TAP] = v.name }
    suspend fun setNameTap(v: TapAction) = store.edit { it[NAME_TAP] = v.name }
    suspend fun setCopyFirst(v: Boolean) = store.edit { it[COPY_FIRST] = v }
    suspend fun setUserCardButtonsFirst(v: Boolean) = store.edit { it[USER_CARD_BUTTONS_FIRST] = v }
    suspend fun setCatchUpSummary(v: Boolean) = store.edit { it[CATCH_UP_SUMMARY] = v }
    suspend fun setAssistantActions(v: Boolean) = store.edit { it[ASSISTANT_ACTIONS] = v }
    suspend fun setColorfulCategories(v: Boolean) = store.edit { it[COLORFUL_CATEGORIES] = v }
    suspend fun setSendRepeats(v: Boolean) = store.edit { it[SEND_REPEATS] = v }
    suspend fun setMessageLimit(v: Int) = store.edit { it[LIMIT] = v }
    // List settings are changed from the stored value inside one edit, so quick successive changes
    // cannot undo each other. Stored comma-separated, as they always were.
    suspend fun updateMentionKeywords(change: (List<String>) -> List<String>): Boolean =
        updateList(KEYWORDS, ::words, MAX_KEYWORDS, change)
    suspend fun updateMuteKeywords(change: (List<String>) -> List<String>): Boolean =
        updateList(MUTE_KEYWORDS, ::words, MAX_KEYWORDS, change)

    /**
     * Writes the list [change] makes of the stored one, and returns whether all of it found room. A
     * list above [max] from before there was a limit keeps its length.
     */
    private suspend fun updateList(
        key: Preferences.Key<String>,
        read: (String?) -> List<String>,
        max: Int,
        change: (List<String>) -> List<String>,
    ): Boolean {
        var room = true
        store.edit { p ->
            val current = read(p[key])
            val wanted = change(current)
            val kept = wanted.take(maxOf(max, current.size))
            room = kept.size == wanted.size
            p[key] = kept.joinToString(",")
        }
        return room
    }

    suspend fun setAnimatedEmotes(v: Boolean) = store.edit { it[ANIMATED] = v }
    suspend fun setSlowIdleEmotes(v: Boolean) = store.edit { it[SLOW_IDLE_EMOTES] = v }
    suspend fun setThemeMode(v: ThemeMode) = store.edit { it[THEME_MODE] = v.name }
    suspend fun setDynamicColor(v: Boolean) = store.edit { it[DYNAMIC_COLOR] = v }
    suspend fun setPureBlack(v: Boolean) = store.edit { it[PURE_BLACK] = v }
    suspend fun setAlternateBackground(v: Boolean) = store.edit { it[ALTERNATE_BG] = v }
    suspend fun setMessageDividers(v: Boolean) = store.edit { it[MESSAGE_DIVIDERS] = v }
    suspend fun setHighlightColor(v: Int) = store.edit { it[HIGHLIGHT_COLOR] = v }
    suspend fun setLoadHistory(v: Boolean) = store.edit { it[LOAD_HISTORY] = v }
    suspend fun setSmoothScrolling(v: Boolean) = store.edit { it[SMOOTH_SCROLLING] = v }
    suspend fun setEmotesEnabled(v: Boolean) = store.edit { it[EMOTES_ENABLED] = v }
    suspend fun setZeroWidthEmotes(v: Boolean) = store.edit { it[ZERO_WIDTH] = v }
    suspend fun setShowUnlisted7tv(v: Boolean) = store.edit { it[UNLISTED_7TV] = v }
    suspend fun setSevenTvEvents(v: Boolean) = store.edit { it[SEVENTV_EVENTS] = v }
    suspend fun setSevenTvPaints(v: Boolean) = store.edit { it[SEVENTV_PAINTS] = v }
    suspend fun setOwnSevenTvStyleForOthers(v: Boolean) = store.edit { it[OWN_SEVENTV_STYLE_FOR_OTHERS] = v }
    suspend fun setFfzChannelBadges(v: Boolean) = store.edit { it[FFZ_CHANNEL_BADGES] = v }
    suspend fun setFfzEffects(v: Boolean) = store.edit { it[FFZ_EFFECTS] = v }
    suspend fun setUnreadInTitleBar(v: Boolean) = store.edit { it[UNREAD_TITLE_BAR] = v }
    suspend fun setChannelTabs(v: Boolean) = store.edit { it[CHANNEL_TABS] = v }
    suspend fun setEmoteSuggestions(v: Boolean) = store.edit { it[EMOTE_SUGGESTIONS] = v }
    suspend fun setUserSuggestions(v: Boolean) = store.edit { it[USER_SUGGESTIONS] = v }
    suspend fun setBotCommands(bot: Bot, on: Boolean) = store.edit { p ->
        val off = botCommandsOff(p[BOT_COMMANDS_OFF])
        p[BOT_COMMANDS_OFF] = (if (on) off - bot else off + bot).joinToString(",") { it.name }
    }
    suspend fun setMentionWithAt(v: Boolean) = store.edit { it[MENTION_WITH_AT] = v }
    suspend fun setBuildStripe(v: Boolean) = store.edit { it[BUILD_STRIPE] = v }
    suspend fun setReadOnly(v: Boolean) = store.edit { it[READ_ONLY] = v }
    suspend fun setDeletedMessages(v: DeletedMessages) = store.edit { it[DELETED_MESSAGES] = v.name }
    suspend fun setUpdateCheck(v: Boolean) = store.edit { it[UPDATE_CHECK] = v }
    suspend fun setInlineImages(v: Boolean) = store.edit { it[INLINE_IMAGES] = v }
    suspend fun setShowGifs(v: Boolean) = store.edit { it[SHOW_GIFS] = v }
    /**
     * Adds hosts new in [ImageLinks.DEFAULT_HOSTS] to an image host list the install has stored; a
     * missing list already means the defaults.
     */
    private suspend fun giveNewImageHosts() = store.edit { p ->
        val given = p[IMAGE_HOSTS_GIVEN]?.let(::words) ?: ImageLinks.FIRST_DEFAULT_HOSTS
        if (given.containsAll(ImageLinks.DEFAULT_HOSTS)) return@edit
        p[IMAGE_HOSTS]?.let { p[IMAGE_HOSTS] = ImageLinks.withNewDefaults(hosts(it), given).joinToString(",") }
        p[IMAGE_HOSTS_GIVEN] = (given + ImageLinks.DEFAULT_HOSTS).distinct().joinToString(",")
    }

    suspend fun setUploader(v: String) = store.edit { it[UPLOADER] = v }
    suspend fun setRemovePictureInfo(v: Boolean) = store.edit { it[REMOVE_PICTURE_INFO] = v }
    suspend fun updateImageHosts(change: (List<String>) -> List<String>): Boolean =
        updateList(IMAGE_HOSTS, ::hosts, MAX_IMAGE_HOSTS, change)
    suspend fun setPostSite(site: PostSite, on: Boolean) = store.edit { p ->
        val sites = postSites(p[POST_SITES])
        p[POST_SITES] = (if (on) sites + site else sites - site).joinToString(",") { it.name }
    }
    suspend fun setBlurNsfwPosts(v: Boolean) = store.edit { it[BLUR_NSFW_POSTS] = v }
    suspend fun updatePostCard(site: PostSite, change: (PostCardSettings) -> PostCardSettings) =
        store.edit { p -> PostCardStore.write(p, site, change(PostCardStore.read(p, site))) }
    suspend fun setFullLinks(v: Boolean) = store.edit { it[FULL_LINKS] = v }
    suspend fun setLinksInApp(v: Boolean) = store.edit { it[LINKS_IN_APP] = v }
    suspend fun setPostsInTheirApp(v: Boolean) = store.edit { it[POSTS_IN_THEIR_APP] = v }
    suspend fun setLinksFullScreen(v: Boolean) = store.edit { it[LINKS_FULL_SCREEN] = v }
    suspend fun setChatAboveLinks(v: Boolean) = store.edit { it[CHAT_ABOVE_LINKS] = v }
    suspend fun setUserCardAttachments(v: Boolean) = store.edit { it[USER_CARD_ATTACHMENTS] = v }
    suspend fun setMobileData(v: MobileData) = store.edit { it[MOBILE_DATA] = v.name }
    suspend fun setCarouselChannels(v: Boolean) = store.edit { it[CAROUSEL_CHANNELS] = v }
    suspend fun setHaptics(v: Boolean) = store.edit { it[HAPTICS] = v }
    suspend fun setKeepScreenOn(v: Boolean) = store.edit { it[KEEP_SCREEN_ON] = v }
    suspend fun setKeepScreenOnWhenQuiet(v: Boolean) = store.edit { it[KEEP_SCREEN_ON_WHEN_QUIET] = v }
    suspend fun setSeasonalAppIcons(v: Boolean) = store.edit { it[SEASONAL_APP_ICONS] = v }
    suspend fun setBubbles(v: Boolean) = store.edit { it[BUBBLES] = v }
    suspend fun setCloseWithApp(v: Boolean) = store.edit { it[CLOSE_WITH_APP] = v }
    suspend fun setLiveNotifications(v: Boolean) = store.edit { it[LIVE_NOTIFICATIONS] = v }
    suspend fun setSenderAvatars(v: Boolean) = store.edit { it[SENDER_AVATARS] = v }
    suspend fun setSpecialMessage(kind: SpecialMessage, on: Boolean) = store.edit { p ->
        val off = specialMessagesOff(p)
        p[SPECIAL_MESSAGES_OFF] = (if (on) off - kind else off + kind).joinToString(",") { it.name }
        p.remove(FIRST_MESSAGES)
    }
    suspend fun setNameColors(v: NameColorPalette) = store.edit { it[NAME_COLORS] = v.name }
    suspend fun updateBadgeProviders(change: (Set<BadgeProvider>) -> Set<BadgeProvider>) =
        store.edit { p -> writeBadgeProviders(p, change(badgeProviders(p))) }
    suspend fun updateEmoteProviders(change: (Set<EmoteProvider>) -> Set<EmoteProvider>) =
        store.edit { p -> p[EMOTE_PROVIDERS] = change(emoteProviders(p[EMOTE_PROVIDERS])).joinToString(",") { it.name } }
    suspend fun setGlobalEmotes(provider: EmoteProvider, on: Boolean) = store.edit { p ->
        val off = emoteProviderNames(p[GLOBAL_EMOTES_OFF].orEmpty())
        p[GLOBAL_EMOTES_OFF] = (if (on) off - provider else off + provider).joinToString(",") { it.name }
    }

    /** The version whose changelog the user has read. Null until one was read. */
    val seenVersion: Flow<String?> = store.data.map { it[SEEN_VERSION] }

    suspend fun setSeenVersion(v: String) = store.edit { it[SEEN_VERSION] = v }

    /** Whether the screen explaining notifications was shown after the first login. */
    val notificationIntroSeen: Flow<Boolean> = store.data.map { it[NOTIFICATION_INTRO_SEEN] ?: false }

    suspend fun setNotificationIntroSeen() = store.edit { it[NOTIFICATION_INTRO_SEEN] = true }

    /** The last year whose look back was opened, which takes the confetti off the gear; 0 if none. */
    val recapOpenedYear: Flow<Int> = store.data.map { it[RECAP_OPENED_YEAR] ?: 0 }

    suspend fun setRecapOpenedYear(year: Int) = store.edit { it[RECAP_OPENED_YEAR] = year }

    /** The last year whose card atop the settings was hidden; it stays under Stats. 0 if none. */
    val recapHiddenYear: Flow<Int> = store.data.map { it[RECAP_HIDDEN_YEAR] ?: 0 }

    suspend fun setRecapHiddenYear(year: Int) = store.edit { it[RECAP_HIDDEN_YEAR] = year }

    /**
     * When the last backup was saved, in epoch milliseconds; 0 if none was. Not part of [Settings]:
     * a restored backup must not bring its own date along.
     */
    val lastBackupAt: Flow<Long> = store.data.map { it[LAST_BACKUP_AT] ?: 0L }

    suspend fun setLastBackupAt(millis: Long) = store.edit { it[LAST_BACKUP_AT] = millis }

    /** The settings categories marked as new that were opened, which takes the mark off. */
    val openedNewCategories: Flow<Set<String>> = store.data.map { it[OPENED_NEW_CATEGORIES].orEmpty() }

    suspend fun addOpenedNewCategory(name: String) =
        store.edit { it[OPENED_NEW_CATEGORIES] = it[OPENED_NEW_CATEGORIES].orEmpty() + name }

    /**
     * How high the keyboard stood, upright and on its side, in px; 0 where it was not up yet. Not
     * part of [Settings]: it belongs to this phone and its keyboard, not to a backup.
     */
    val keyboardHeights: Flow<Pair<Int, Int>> = store.data.map { (it[KEYBOARD_UPRIGHT] ?: 0) to (it[KEYBOARD_SIDEWAYS] ?: 0) }

    suspend fun setKeyboardHeights(upright: Int, sideways: Int) = store.edit {
        it[KEYBOARD_UPRIGHT] = upright
        it[KEYBOARD_SIDEWAYS] = sideways
    }

    /** Whether the onboarding was gone through. Null until [decideOnboarding] has run once. */
    val onboardingSeen: Flow<Boolean?> = store.data.map { it[ONBOARDING_SEEN] }

    suspend fun setOnboardingSeen(v: Boolean) = store.edit { it[ONBOARDING_SEEN] = v }

    /** Somebody who updates from a version without the onboarding knows the app already. */
    suspend fun decideOnboarding(firstStart: Boolean) = store.edit {
        if (it[ONBOARDING_SEEN] == null) it[ONBOARDING_SEEN] = !firstStart
    }

    /**
     * The release GitHub reported at the last check (JSON) and when that was. Not part of
     * [Settings]: it is not a user choice and must not travel with a backup.
     */
    val availableUpdate: Flow<String?> = store.data.map { it[AVAILABLE_UPDATE] }
    val updateCheckedAt: Flow<Long?> = store.data.map { it[UPDATE_CHECKED_AT] }

    suspend fun setAvailableUpdate(json: String, checkedAt: Long) = store.edit {
        it[AVAILABLE_UPDATE] = json
        it[UPDATE_CHECKED_AT] = checkedAt
    }

    /**
     * The app icon picked by hand (an [me.lesh.chatter.util.AppIcon] name) and the season window
     * whose icon was set by itself last. Not part of [Settings]: the launcher holds the icon itself,
     * and a backup must not change it.
     */
    suspend fun ownAppIcon(): String? = store.data.first()[OWN_APP_ICON]
    suspend fun setOwnAppIcon(name: String) = store.edit { it[OWN_APP_ICON] = name }
    suspend fun lastAutoAppIcon(): String? = store.data.first()[LAST_AUTO_APP_ICON]
    suspend fun setLastAutoAppIcon(window: String) = store.edit { it[LAST_AUTO_APP_ICON] = window }

    /**
     * Writes every setting, for restoring a backup. New settings must be added here, or a restore
     * leaves them unchanged.
     */
    suspend fun replaceAll(s: Settings) = store.edit { p ->
        p[FONT_SIZE] = s.fontSize
        p[LINE_SPACING] = s.lineSpacing.name
        p[EMOTE_SIZE] = s.emoteSize.name
        p[TIMESTAMP_FORMAT] = s.timestamps.name
        p[NAME_STYLE] = s.nameStyle.name
        p[LIMIT] = s.messageLimit
        p[KEYWORDS] = s.mentionKeywords.joinToString(",")
        p[MUTE_KEYWORDS] = s.muteKeywords.joinToString(",")
        p[ANIMATED] = s.animatedEmotes
        p[SLOW_IDLE_EMOTES] = s.slowIdleEmotes
        p[THEME_MODE] = s.themeMode.name
        p[DYNAMIC_COLOR] = s.dynamicColor
        p[PURE_BLACK] = s.pureBlack
        p[ALTERNATE_BG] = s.alternateBackground
        p[MESSAGE_DIVIDERS] = s.messageDividers
        p[HIGHLIGHT_COLOR] = s.highlightColor
        p[LOAD_HISTORY] = s.loadHistory
        p[SMOOTH_SCROLLING] = s.smoothScrolling
        p[EMOTES_ENABLED] = s.emotesEnabled
        p[ZERO_WIDTH] = s.zeroWidthEmotes
        p[UNLISTED_7TV] = s.showUnlisted7tv
        p[SEVENTV_EVENTS] = s.sevenTvEvents
        p[SEVENTV_PAINTS] = s.sevenTvPaints
        p[OWN_SEVENTV_STYLE_FOR_OTHERS] = s.ownSevenTvStyleForOthers
        p[FFZ_CHANNEL_BADGES] = s.ffzChannelBadges
        p[FFZ_EFFECTS] = s.ffzEffects
        p[UNREAD_TITLE_BAR] = s.unreadInTitleBar
        p[CHANNEL_TABS] = s.channelTabs
        p[EMOTE_SUGGESTIONS] = s.emoteSuggestions
        p[USER_SUGGESTIONS] = s.userSuggestions
        p[BOT_COMMANDS_OFF] = (Bot.entries - s.botCommands).joinToString(",") { it.name }
        p[MENTION_WITH_AT] = s.mentionWithAt
        p[BUILD_STRIPE] = s.buildStripe
        p[READ_ONLY] = s.readOnly
        p[DELETED_MESSAGES] = s.deletedMessages.name
        p[UPDATE_CHECK] = s.updateCheck
        p[INLINE_IMAGES] = s.inlineImages
        p[IMAGE_HOSTS] = s.imageHosts.joinToString(",")
        p[UPLOADER] = s.uploader
        p[REMOVE_PICTURE_INFO] = s.removePictureInfo
        p[SHOW_GIFS] = s.showGifs
        p[POST_SITES] = s.postSites.joinToString(",") { it.name }
        p[BLUR_NSFW_POSTS] = s.blurNsfwPosts
        PostSite.entries.forEach { PostCardStore.write(p, it, s.postCard(it)) }
        p[FULL_LINKS] = s.fullLinks
        p[LINKS_IN_APP] = s.linksInApp
        p[POSTS_IN_THEIR_APP] = s.postsInTheirApp
        p[LINKS_FULL_SCREEN] = s.linksFullScreen
        p[CHAT_ABOVE_LINKS] = s.chatAboveLinks
        p[USER_CARD_ATTACHMENTS] = s.userCardAttachments
        p[MOBILE_DATA] = s.mobileData.name
        p[CAROUSEL_CHANNELS] = s.carouselChannels
        p[HAPTICS] = s.haptics
        p[KEEP_SCREEN_ON] = s.keepScreenOn
        p[KEEP_SCREEN_ON_WHEN_QUIET] = s.keepScreenOnWhenQuiet
        p[SEASONAL_APP_ICONS] = s.seasonalAppIcons
        p[BUBBLES] = s.bubbles
        p[CLOSE_WITH_APP] = s.closeWithApp
        p[LIVE_NOTIFICATIONS] = s.liveNotifications
        p[SENDER_AVATARS] = s.senderAvatars
        p.remove(FIRST_MESSAGES)
        p[SPECIAL_MESSAGES_OFF] = (SpecialMessage.entries - s.specialMessages).joinToString(",") { it.name }
        p[NAME_COLORS] = s.nameColors.name
        p[MESSAGE_TAP] = s.messageTap.name
        p[NAME_TAP] = s.nameTap.name
        p[COPY_FIRST] = s.copyFirst
        p[USER_CARD_BUTTONS_FIRST] = s.userCardButtonsFirst
        p[CATCH_UP_SUMMARY] = s.catchUpSummary
        p[ASSISTANT_ACTIONS] = s.assistantActions
        p[COLORFUL_CATEGORIES] = s.colorfulCategories
        p[SEND_REPEATS] = s.sendRepeats
        writeBadgeProviders(p, s.badgeProviders)
        p[EMOTE_PROVIDERS] = s.emoteProviders.joinToString(",") { it.name }
        p[GLOBAL_EMOTES_OFF] = s.globalEmotesOff.joinToString(",") { it.name }
    }

    /**
     * Names of the most recently used emotes, newest first. Not part of [settings]: they change with
     * every emote used, and every screen reading the settings would be drawn again.
     */
    val recentEmotes: StateFlow<List<String>> = store.data
        .map { p -> p[RECENT_EMOTES].orEmpty().split(' ').filter { it.isNotEmpty() } }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun setRecentEmotes(names: List<String>) = store.edit { it[RECENT_EMOTES] = names.joinToString(" ") }

    suspend fun addRecentEmote(name: String) = store.edit { p ->
        val list = p[RECENT_EMOTES].orEmpty().split(' ').filter { it.isNotEmpty() && it != name }
        p[RECENT_EMOTES] = (listOf(name) + list).take(MAX_RECENT).joinToString(" ")
    }

    companion object {
        /** In each of the two lists, of highlighted and of hidden words. */
        const val MAX_KEYWORDS = 1000
        const val MAX_IMAGE_HOSTS = 200

        private fun words(raw: String?): List<String> = raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

        // Only a missing key means defaults; a list the user emptied stays empty.
        private fun hosts(raw: String?): List<String> =
            raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: ImageLinks.DEFAULT_HOSTS

        private fun specialMessagesOff(p: Preferences): Set<SpecialMessage> {
            val off = p[SPECIAL_MESSAGES_OFF].orEmpty().split(',')
                .mapNotNull { v -> SpecialMessage.entries.firstOrNull { it.name == v } }.toSet()
            return if (p[FIRST_MESSAGES] == false) off + SpecialMessage.FirstMessage else off
        }

        /** The bots turned off, so that one Chatter learns later starts turned on. */
        private fun botCommandsOff(raw: String?): Set<Bot> =
            raw.orEmpty().split(',').mapNotNull { v -> Bot.entries.firstOrNull { it.name == v } }.toSet()

        private fun postSites(raw: String?): Set<PostSite> =
            raw.orEmpty().split(',').mapNotNull { v -> PostSite.entries.firstOrNull { it.name == v } }.toSet()

        private fun badgeProviders(p: Preferences): Set<BadgeProvider> {
            val all = BadgeProvider.entries.toSet()
            p[BADGE_PROVIDERS_OFF]?.let { return all - badgeProviderNames(it) }
            val on = p[BADGE_PROVIDERS] ?: return all
            return all - (BadgeProvider.BEFORE_FFZ - badgeProviderNames(on))
        }

        private fun writeBadgeProviders(p: MutablePreferences, on: Set<BadgeProvider>) {
            p[BADGE_PROVIDERS_OFF] = (BadgeProvider.entries - on).joinToString(",") { it.name }
            p.remove(BADGE_PROVIDERS)
        }

        private fun badgeProviderNames(raw: String): Set<BadgeProvider> =
            raw.split(',').mapNotNull { v -> BadgeProvider.entries.firstOrNull { it.name == v } }.toSet()

        private fun emoteProviders(raw: String?): Set<EmoteProvider> = raw?.let(::emoteProviderNames) ?: EmoteProvider.entries.toSet()

        private fun emoteProviderNames(raw: String): Set<EmoteProvider> =
            raw.split(',').mapNotNull { v -> EmoteProvider.entries.firstOrNull { it.name == v } }.toSet()

        private val FONT_SIZE = floatPreferencesKey("font_size")
        private val LINE_SPACING = stringPreferencesKey("line_spacing")
        private val EMOTE_SIZE = stringPreferencesKey("emote_size")
        private val TIMESTAMPS = booleanPreferencesKey("timestamps")
        private val TIMESTAMP_FORMAT = stringPreferencesKey("timestamp_format")
        private val NAME_STYLE = stringPreferencesKey("name_style")
        private val LIMIT = intPreferencesKey("message_limit")
        private val KEYWORDS = stringPreferencesKey("mention_keywords")
        private val MUTE_KEYWORDS = stringPreferencesKey("mute_keywords")
        private val ANIMATED = booleanPreferencesKey("animated_emotes")
        private val SLOW_IDLE_EMOTES = booleanPreferencesKey("slow_idle_emotes")
        private val RECENT_EMOTES = stringPreferencesKey("recent_emotes")
        private val THEME_MODE = stringPreferencesKey("theme_mode")
        private val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val PURE_BLACK = booleanPreferencesKey("pure_black")
        private val ALTERNATE_BG = booleanPreferencesKey("alternate_background")
        private val MESSAGE_DIVIDERS = booleanPreferencesKey("message_dividers")
        private val HIGHLIGHT_COLOR = intPreferencesKey("highlight_color")
        private val LOAD_HISTORY = booleanPreferencesKey("load_history")
        private val SMOOTH_SCROLLING = booleanPreferencesKey("smooth_scrolling")
        private val EMOTES_ENABLED = booleanPreferencesKey("emotes_enabled")
        private val ZERO_WIDTH = booleanPreferencesKey("zero_width_emotes")
        private val UNLISTED_7TV = booleanPreferencesKey("show_unlisted_7tv")
        private val SEVENTV_EVENTS = booleanPreferencesKey("seventv_events")
        private val SEVENTV_PAINTS = booleanPreferencesKey("seventv_paints")
        private val OWN_SEVENTV_STYLE_FOR_OTHERS = booleanPreferencesKey("own_seventv_style_for_others")
        private val FFZ_CHANNEL_BADGES = booleanPreferencesKey("ffz_channel_badges")
        private val FFZ_EFFECTS = booleanPreferencesKey("ffz_effects")
        private val UNREAD_TITLE_BAR = booleanPreferencesKey("unread_title_bar")
        private val CHANNEL_TABS = booleanPreferencesKey("channel_tabs")
        private val EMOTE_SUGGESTIONS = booleanPreferencesKey("emote_suggestions")
        private val USER_SUGGESTIONS = booleanPreferencesKey("user_suggestions")
        private val BOT_COMMANDS_OFF = stringPreferencesKey("bot_commands_off")
        private val MENTION_WITH_AT = booleanPreferencesKey("mention_with_at")
        private val BUILD_STRIPE = booleanPreferencesKey("build_stripe")
        private val READ_ONLY = booleanPreferencesKey("read_only")
        private val SHOW_DELETED = booleanPreferencesKey("show_deleted")
        private val DELETED_MESSAGES = stringPreferencesKey("deleted_messages")
        private val UPDATE_CHECK = booleanPreferencesKey("update_check")
        private val INLINE_IMAGES = booleanPreferencesKey("inline_images")
        private val SHOW_GIFS = booleanPreferencesKey("show_gifs")
        private val POST_SITES = stringPreferencesKey("post_sites")
        private val BLUR_NSFW_POSTS = booleanPreferencesKey("blur_nsfw_posts")
        private val FULL_LINKS = booleanPreferencesKey("full_links")
        private val LINKS_IN_APP = booleanPreferencesKey("links_in_app")
        private val POSTS_IN_THEIR_APP = booleanPreferencesKey("posts_in_their_app")
        private val LINKS_FULL_SCREEN = booleanPreferencesKey("links_full_screen")
        private val CHAT_ABOVE_LINKS = booleanPreferencesKey("chat_above_links")
        private val USER_CARD_ATTACHMENTS = booleanPreferencesKey("user_card_attachments")
        private val MOBILE_DATA = stringPreferencesKey("mobile_data")
        private val IMAGE_HOSTS = stringPreferencesKey("image_hosts")
        private val UPLOADER = stringPreferencesKey("uploader")
        private val REMOVE_PICTURE_INFO = booleanPreferencesKey("remove_picture_info")
        /** Default hosts this install has been given, so each is added only once. */
        private val IMAGE_HOSTS_GIVEN = stringPreferencesKey("image_hosts_given")
        private val CAROUSEL_CHANNELS = booleanPreferencesKey("carousel_channels")
        private val HAPTICS = booleanPreferencesKey("haptics")
        private val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEEP_SCREEN_ON_WHEN_QUIET = booleanPreferencesKey("keep_screen_on_when_quiet")
        private val SEASONAL_APP_ICONS = booleanPreferencesKey("seasonal_app_icons")
        private val BUBBLES = booleanPreferencesKey("chat_bubbles")
        private val CLOSE_WITH_APP = booleanPreferencesKey("close_with_app")
        private val LIVE_NOTIFICATIONS = booleanPreferencesKey("live_notifications")
        private val SENDER_AVATARS = booleanPreferencesKey("notification_sender_avatars")
        private val EMOTE_PROVIDERS = stringPreferencesKey("emote_providers")
        private val GLOBAL_EMOTES_OFF = stringPreferencesKey("global_emotes_off")
        // The ones turned on; read until the first change writes BADGE_PROVIDERS_OFF.
        private val BADGE_PROVIDERS = stringPreferencesKey("badge_providers")
        // The ones turned off, so a provider added later starts on.
        private val BADGE_PROVIDERS_OFF = stringPreferencesKey("badge_providers_off")
        private val NAME_COLORS = stringPreferencesKey("name_colors")
        // First messages had a switch of their own; a false here still turns them off.
        private val FIRST_MESSAGES = booleanPreferencesKey("highlight_first_messages")
        // The ones turned off, so a kind added later starts on.
        private val SPECIAL_MESSAGES_OFF = stringPreferencesKey("special_messages_off")
        private val MESSAGE_TAP = stringPreferencesKey("message_tap")
        private val NAME_TAP = stringPreferencesKey("name_tap")
        private val COPY_FIRST = booleanPreferencesKey("copy_first")
        private val USER_CARD_BUTTONS_FIRST = booleanPreferencesKey("user_card_buttons_first")
        private val CATCH_UP_SUMMARY = booleanPreferencesKey("catch_up_summary")
        private val ASSISTANT_ACTIONS = booleanPreferencesKey("assistant_actions")
        private val COLORFUL_CATEGORIES = booleanPreferencesKey("colorful_categories")
        private val SEND_REPEATS = booleanPreferencesKey("send_repeats")
        private val SEEN_VERSION = stringPreferencesKey("seen_changelog_version")
        private val NOTIFICATION_INTRO_SEEN = booleanPreferencesKey("notification_intro_seen")
        private val ONBOARDING_SEEN = booleanPreferencesKey("onboarding_seen")
        private val RECAP_OPENED_YEAR = intPreferencesKey("recap_opened_year")
        private val RECAP_HIDDEN_YEAR = intPreferencesKey("recap_hidden_year")
        private val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        private val OPENED_NEW_CATEGORIES = stringSetPreferencesKey("opened_new_categories")
        private val KEYBOARD_UPRIGHT = intPreferencesKey("keyboard_height_upright")
        private val KEYBOARD_SIDEWAYS = intPreferencesKey("keyboard_height_sideways")
        private val AVAILABLE_UPDATE = stringPreferencesKey("available_update")
        private val OWN_APP_ICON = stringPreferencesKey("own_app_icon")
        private val LAST_AUTO_APP_ICON = stringPreferencesKey("last_auto_app_icon")
        private val UPDATE_CHECKED_AT = longPreferencesKey("update_checked_at")
        private const val MAX_RECENT = 40
    }
}
