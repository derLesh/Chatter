package me.lesh.chatter.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHistory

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

/** The icon services turned on, the first to ask first. */
val Settings.siteIconsAskedFrom: List<SiteIconSource>
    get() = SiteIconSource.ordered(siteIconOrder).filter { it in siteIconSources }

/** Height of a chat line, as a multiple of the text size. */
enum class LineSpacing(val factor: Float) { Compact(1.2f), Normal(1.45f), Roomy(1.75f) }

/** How a chatter's name is shown; see [me.lesh.chatter.chat.chatterName]. */
enum class NameStyle { DisplayName, Login, OtherScripts, Both }

enum class EmoteSize { Normal, Large }

/** What tapping a message or its name does. Holding always opens the user card. */
enum class TapAction { Reply, UserCard, Mention, Nothing }

/** How a deleted message is shown. [TextReplaced] leaves its author and says that it was deleted. */
enum class DeletedMessages { StruckThrough, GrayedOut, TextReplaced, Hidden }

/** How the chat's pages are sorted. [Own] is as the user arranged them, the last three put some in front. */
enum class ChannelOrder { Own, Alphabetical, Live, Unread, Mentions }

/** Whether a typed emote name becomes the emote on its own, only after a tap on its suggestion, or stays text. */
enum class TypedEmoteNames { On, Confirm, Off }

/** Messages Twitch draws in a way of their own, each shown that way only while turned on. */
enum class SpecialMessage { GiantEmote, Highlighted, Effect, Reward, WatchStreak, FirstMessage }

/**
 * Serialized only into a [SettingsBackup]. A set that starts with everything on goes in as an
 * [OffList] there, so a value added later starts on after restoring an older backup too.
 *
 * A new setting touches six places:
 * 1. this class
 * 2. its key in [StoredSettings], with a line in `read` and `writeAll`
 * 3. a setter in [SettingsRepository]
 * 4. a setter in `ui/settings/SettingSetters.kt`
 * 5. a row on its page in `ui/settings/`
 * 6. a line in `SEARCH_INDEX` in `ui/settings/SettingsSearchPage.kt`, so the search finds it
 *
 * A new category also gets the day of its release as `SettingsPage.released`, which marks it as new.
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
    val alternateBackground: Boolean = false,
    val messageDividers: Boolean = false,
    /** Mention highlight: [HIGHLIGHT_DEFAULT] (red), [HIGHLIGHT_ACCENT] (theme color) or an ARGB color. */
    val highlightColor: Int = HIGHLIGHT_DEFAULT,
    /** Load recent messages from the recent-messages service when joining a channel. */
    val loadHistory: Boolean = true,
    /** Animate new messages into view instead of jumping. */
    val smoothScrolling: Boolean = false,
    val emotesEnabled: Boolean = true,
    /** Draw zero-width emotes on top of the previous emote; off shows them next to it. */
    val zeroWidthEmotes: Boolean = true,
    val showUnlisted7tv: Boolean = false,
    /** Live 7TV emote changes as notices in the chat. */
    val sevenTvEvents: Boolean = true,
    /** Names drawn with the gradient or picture their owner picked on 7TV. */
    val sevenTvPaints: Boolean = true,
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
    val emoteSuggestions: Boolean = true,
    val typedEmoteNames: TypedEmoteNames = TypedEmoteNames.Off,
    /** Suggest recent chatters after an "@". */
    val userSuggestions: Boolean = true,
    /** Suggest emotes and names one letter off when nothing matches. */
    val forgiveTypos: Boolean = false,
    /** The bots whose commands are suggested while one is typed, like "!discord". */
    @SerialName("botCommandsOff") @Serializable(OffList.Bots::class)
    val botCommands: Set<Bot> = Bot.entries.toSet(),
    /** Put an "@" in front of a suggested name. */
    val mentionWithAt: Boolean = true,
    /** A strip of the build's icon at the left of the input; only offered in Dev and Nightly. */
    val buildStripe: Boolean = true,
    /** Characters left shown in the input from the first one typed, not only near Twitch's limit. */
    val alwaysCountCharacters: Boolean = false,
    /** The chat makes room for the message being answered too, which otherwise lies over its newest lines. */
    val chatAboveReply: Boolean = false,
    val deletedMessages: DeletedMessages = DeletedMessages.StruckThrough,
    /** Under [DeletedMessages.Hidden], strike them through in channels the user moderates instead. */
    val showDeletedWhereMod: Boolean = false,
    /** Check GitHub daily for a newer version; only in the GitHub APK. */
    val updateCheck: Boolean = true,
    /** Show linked images instead of their URL. */
    val inlineImages: Boolean = true,
    /** The only hosts linked images are loaded from. */
    val imageHosts: List<String> = ImageLinks.DEFAULT_HOSTS,
    /** The id of the upload site pictures go to, unless the send screen picks another for one. */
    val uploader: String = PresetUploader.Nuuls.id,
    /** Take location, camera and time out of a picture before it is uploaded. */
    val removePictureInfo: Boolean = true,
    /** Off, so nobody's pictures lose quality without having asked for it. */
    val shrinkPictures: Boolean = false,
    /** How many uploads Recent uploads keeps, one of [UploadHistory.KEEP_OPTIONS]. */
    val recentUploadsKept: Int = UploadHistory.DEFAULT_KEEP,
    /** Show the GIFs subs post instead of their title. */
    val showGifs: Boolean = true,
    /** Sites whose links to a post are shown as a card; each post is fetched from that site. */
    val postSites: Set<PostSite> = emptySet(),
    /** Blur the picture of a post marked NSFW until it is tapped. */
    val blurNsfwPosts: Boolean = true,
    /** What the cards of each site show; read through [postCard]. */
    val postCards: Map<PostSite, PostCardSettings> = PostCardSettings.DEFAULTS,
    val fullLinks: Boolean = false,
    /** Draw the site's icon in front of a link; see [me.lesh.chatter.chat.SiteIcons]. */
    val siteIcons: Boolean = false,
    /** The services [siteIcons] are asked from; see [siteIconsAskedFrom]. */
    @SerialName("siteIconSourcesOff") @Serializable(OffList.SiteIcons::class)
    val siteIconSources: Set<SiteIconSource> = SiteIconSource.entries.toSet(),
    /** Every icon service, the first asked first, turned on or not; read through [siteIconsAskedFrom]. */
    val siteIconOrder: List<SiteIconSource> = SiteIconSource.entries,
    /** Open web links over the app as a Custom Tab instead of switching to the browser. */
    val linksInApp: Boolean = true,
    /** With [linksInApp], links to the sites with cards still open in their app when it is installed. */
    val postsInTheirApp: Boolean = true,
    /** With [linksInApp], the tab takes the whole screen instead of a sheet over the chat. */
    val linksFullScreen: Boolean = false,
    /** With [linksInApp], the chat shrinks to the space above the sheet, so its newest lines stay in view. */
    val chatAboveLinks: Boolean = true,
    /** Whispers of the active account also show in every open chat, besides the inbox. */
    val whispersInChat: Boolean = true,
    /** Leaves out the line for each person who got a sub from a gift of many. */
    val giftsInOneLine: Boolean = false,
    /** The @ button in the chat that goes through the mentions never on screen. */
    val missedMentionsButton: Boolean = true,
    /** Pictures, GIFs and post cards in the messages of the user card; off leaves them links. */
    val userCardAttachments: Boolean = true,
    /** Leave out linked images, animation and sharp emotes on metered networks. */
    val mobileData: MobileData = MobileData.Normal,
    /** Swiping past the last channel wraps around to the first. */
    val carouselChannels: Boolean = false,
    val channelOrder: ChannelOrder = ChannelOrder.Own,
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
    /** With [keepScreenOn]: darken the chat after a minute without a touch, until the next one. */
    val dimUntilTouched: Boolean = false,
    /** Give the app icon a season's look on its days, and the own one back afterwards. */
    val seasonalAppIcons: Boolean = true,
    /** A notification when a channel goes live; which channels is chosen per channel. */
    val liveNotifications: Boolean = true,
    /** Offer mention notifications as a floating chat bubble over other apps. */
    val bubbles: Boolean = false,
    /** Swiping Chatter out of the recent apps ends the connection, and with it mentions. */
    val closeWithApp: Boolean = false,
    /** A message the user writes on another device makes that channel's mentions read here. */
    val readWhenWritingElsewhere: Boolean = false,
    /** The sender's Twitch avatar in notifications. */
    val senderAvatars: Boolean = true,
    /** Which special messages are shown the way Twitch shows them; see [SpecialMessage]. */
    @SerialName("specialMessagesOff") @Serializable(OffList.SpecialMessages::class)
    val specialMessages: Set<SpecialMessage> = SpecialMessage.entries.toSet(),
    /** How user-picked name colors are adjusted for readability. */
    val nameColors: NameColorPalette = NameColorPalette.HslLuma,
    val messageTap: TapAction = TapAction.Reply,
    /**
     * Pull a message aside to answer it. Swiping then no longer switches channels and a tap no longer
     * answers; see [swipeReplies] and [tapOnMessage].
     */
    val swipeToReply: Boolean = false,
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
    /** Also after a jump to a message, or with the chat scrolled up. */
    val newestAfterSending: Boolean = false,
) {
    /** The emote providers whose lists are loaded: none while emotes are off. */
    val emoteProvidersOn: Set<EmoteProvider> get() = if (emotesEnabled) emoteProviders else emptySet()

    /** Whether swiping answers a message: not while the user only reads, when it switches channels. */
    val swipeReplies: Boolean get() = swipeToReply && !readOnly

    /** [messageTap], except that a stray tap must not answer where swiping does. */
    fun tapOnMessage(guest: Boolean): TapAction =
        if (messageTap == TapAction.Reply && swipeReplies && !guest) TapAction.Nothing else messageTap

    /**
     * Whether every chat has a row for deleted messages, whatever it shows of them. If not,
     * [showDeletedWhereMod] can still bring them back in some.
     */
    val showDeleted: Boolean get() = deletedMessages != DeletedMessages.Hidden

    companion object {
        // ARGB colors are opaque (0xFF......), so these never clash with one.
        const val HIGHLIGHT_DEFAULT = 0
        const val HIGHLIGHT_ACCENT = 1
    }
}
