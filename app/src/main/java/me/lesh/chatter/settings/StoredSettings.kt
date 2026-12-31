package me.lesh.chatter.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHistory

/**
 * How [Settings] are kept in the DataStore: one key each, read back with the older keys some of
 * them replaced, and written all at once for a restore. [SettingsRepository]'s setters change one
 * key at a time through these too.
 */
internal object StoredSettings {
    fun read(p: Preferences): Settings = Settings(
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
        smoothScrolling = p[SMOOTH_SCROLLING] ?: false,
        emotesEnabled = p[EMOTES_ENABLED] ?: true,
        zeroWidthEmotes = p[ZERO_WIDTH] ?: true,
        showUnlisted7tv = p[UNLISTED_7TV] ?: false,
        sevenTvEvents = p[SEVENTV_EVENTS] ?: true,
        sevenTvPaints = p[SEVENTV_PAINTS] ?: true,
        ffzChannelBadges = p[FFZ_CHANNEL_BADGES] ?: true,
        ffzEffects = p[FFZ_EFFECTS] ?: true,
        unreadInTitleBar = p[UNREAD_TITLE_BAR] ?: true,
        channelTabs = p[CHANNEL_TABS] ?: true,
        readOnly = p[READ_ONLY] ?: false,
        emoteSuggestions = p[EMOTE_SUGGESTIONS] ?: true,
        typedEmoteNames = p[TYPED_EMOTE_NAMES]?.let { v -> TypedEmoteNames.entries.firstOrNull { it.name == v } } ?: TypedEmoteNames.Off,
        userSuggestions = p[USER_SUGGESTIONS] ?: true,
        forgiveTypos = p[FORGIVE_TYPOS] ?: false,
        botCommands = Bot.entries.toSet() - botCommandsOff(p[BOT_COMMANDS_OFF]),
        mentionWithAt = p[MENTION_WITH_AT] ?: true,
        buildStripe = p[BUILD_STRIPE] ?: true,
        alwaysCountCharacters = p[ALWAYS_COUNT_CHARACTERS] ?: false,
        chatAboveReply = p[CHAT_ABOVE_REPLY] ?: false,
        // Falls back to the old on/off switch.
        deletedMessages = p[DELETED_MESSAGES]?.let { v -> DeletedMessages.entries.firstOrNull { it.name == v } }
            ?: if (p[SHOW_DELETED] == false) DeletedMessages.Hidden else DeletedMessages.StruckThrough,
        showDeletedWhereMod = p[SHOW_DELETED_WHERE_MOD] ?: false,
        updateCheck = p[UPDATE_CHECK] ?: true,
        inlineImages = p[INLINE_IMAGES] ?: true,
        imageHosts = hosts(p[IMAGE_HOSTS]),
        uploader = p[UPLOADER]?.let(PresetUploader::currentId) ?: PresetUploader.Nuuls.id,
        removePictureInfo = p[REMOVE_PICTURE_INFO] ?: true,
        shrinkPictures = p[SHRINK_PICTURES] ?: false,
        recentUploadsKept = p[RECENT_UPLOADS_KEPT]?.takeIf { it in UploadHistory.KEEP_OPTIONS } ?: UploadHistory.DEFAULT_KEEP,
        showGifs = p[SHOW_GIFS] ?: true,
        postSites = postSites(p[POST_SITES]),
        blurNsfwPosts = p[BLUR_NSFW_POSTS] ?: true,
        postCards = PostSite.entries.associateWith { PostCardStore.read(p, it) },
        fullLinks = p[FULL_LINKS] ?: false,
        siteIcons = p[SITE_ICONS] ?: false,
        siteIconSources = SiteIconSource.entries.toSet() - siteIconSourcesOff(p[SITE_ICON_SOURCES_OFF]),
        siteIconOrder = siteIconOrder(p[SITE_ICON_ORDER]),
        linksInApp = p[LINKS_IN_APP] ?: true,
        postsInTheirApp = p[POSTS_IN_THEIR_APP] ?: true,
        linksFullScreen = p[LINKS_FULL_SCREEN] ?: false,
        chatAboveLinks = p[CHAT_ABOVE_LINKS] ?: true,
        userCardAttachments = p[USER_CARD_ATTACHMENTS] ?: true,
        whispersInChat = p[WHISPERS_IN_CHAT] ?: true,
        missedMentionsButton = p[MISSED_MENTIONS_BUTTON] ?: true,
        mobileData = p[MOBILE_DATA]?.let { v -> MobileData.entries.firstOrNull { it.name == v } } ?: MobileData.Normal,
        carouselChannels = p[CAROUSEL_CHANNELS] ?: false,
        channelOrder = p[CHANNEL_ORDER]?.let { v -> ChannelOrder.entries.firstOrNull { it.name == v } } ?: ChannelOrder.Own,
        haptics = p[HAPTICS] ?: true,
        keepScreenOn = p[KEEP_SCREEN_ON] ?: false,
        keepScreenOnWhenQuiet = p[KEEP_SCREEN_ON_WHEN_QUIET] ?: false,
        seasonalAppIcons = p[SEASONAL_APP_ICONS] ?: true,
        bubbles = p[BUBBLES] ?: false,
        closeWithApp = p[CLOSE_WITH_APP] ?: false,
        liveNotifications = p[LIVE_NOTIFICATIONS] ?: true,
        readWhenWritingElsewhere = p[READ_WHEN_WRITING_ELSEWHERE] ?: false,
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
        newestAfterSending = p[NEWEST_AFTER_SENDING] ?: false,
        nameTap = p[NAME_TAP]?.let { v -> TapAction.entries.firstOrNull { it.name == v } } ?: TapAction.UserCard,
        badgeProviders = badgeProviders(p),
        emoteProviders = emoteProviders(p[EMOTE_PROVIDERS]),
        globalEmotesOff = emoteProviderNames(p[GLOBAL_EMOTES_OFF].orEmpty()),
    )

    /** Every setting, so a restore leaves none of them as it was. A new setting must be added here. */
    fun writeAll(p: MutablePreferences, s: Settings) {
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
        p[FFZ_CHANNEL_BADGES] = s.ffzChannelBadges
        p[FFZ_EFFECTS] = s.ffzEffects
        p[UNREAD_TITLE_BAR] = s.unreadInTitleBar
        p[CHANNEL_TABS] = s.channelTabs
        p[EMOTE_SUGGESTIONS] = s.emoteSuggestions
        p[TYPED_EMOTE_NAMES] = s.typedEmoteNames.name
        p[USER_SUGGESTIONS] = s.userSuggestions
        p[FORGIVE_TYPOS] = s.forgiveTypos
        p[BOT_COMMANDS_OFF] = (Bot.entries - s.botCommands).joinToString(",") { it.name }
        p[MENTION_WITH_AT] = s.mentionWithAt
        p[BUILD_STRIPE] = s.buildStripe
        p[ALWAYS_COUNT_CHARACTERS] = s.alwaysCountCharacters
        p[CHAT_ABOVE_REPLY] = s.chatAboveReply
        p[READ_ONLY] = s.readOnly
        p[DELETED_MESSAGES] = s.deletedMessages.name
        p[SHOW_DELETED_WHERE_MOD] = s.showDeletedWhereMod
        p[UPDATE_CHECK] = s.updateCheck
        p[INLINE_IMAGES] = s.inlineImages
        p[IMAGE_HOSTS] = s.imageHosts.joinToString(",")
        p[UPLOADER] = s.uploader
        p[REMOVE_PICTURE_INFO] = s.removePictureInfo
        p[SHRINK_PICTURES] = s.shrinkPictures
        p[RECENT_UPLOADS_KEPT] = s.recentUploadsKept
        p[SHOW_GIFS] = s.showGifs
        p[POST_SITES] = s.postSites.joinToString(",") { it.name }
        p[BLUR_NSFW_POSTS] = s.blurNsfwPosts
        PostSite.entries.forEach { PostCardStore.write(p, it, s.postCard(it)) }
        p[FULL_LINKS] = s.fullLinks
        p[SITE_ICONS] = s.siteIcons
        p[SITE_ICON_SOURCES_OFF] = (SiteIconSource.entries - s.siteIconSources).joinToString(",") { it.name }
        p[SITE_ICON_ORDER] = SiteIconSource.ordered(s.siteIconOrder).joinToString(",") { it.name }
        p[LINKS_IN_APP] = s.linksInApp
        p[POSTS_IN_THEIR_APP] = s.postsInTheirApp
        p[LINKS_FULL_SCREEN] = s.linksFullScreen
        p[CHAT_ABOVE_LINKS] = s.chatAboveLinks
        p[USER_CARD_ATTACHMENTS] = s.userCardAttachments
        p[WHISPERS_IN_CHAT] = s.whispersInChat
        p[MISSED_MENTIONS_BUTTON] = s.missedMentionsButton
        p[MOBILE_DATA] = s.mobileData.name
        p[CAROUSEL_CHANNELS] = s.carouselChannels
        p[CHANNEL_ORDER] = s.channelOrder.name
        p[HAPTICS] = s.haptics
        p[KEEP_SCREEN_ON] = s.keepScreenOn
        p[KEEP_SCREEN_ON_WHEN_QUIET] = s.keepScreenOnWhenQuiet
        p[SEASONAL_APP_ICONS] = s.seasonalAppIcons
        p[BUBBLES] = s.bubbles
        p[CLOSE_WITH_APP] = s.closeWithApp
        p[LIVE_NOTIFICATIONS] = s.liveNotifications
        p[READ_WHEN_WRITING_ELSEWHERE] = s.readWhenWritingElsewhere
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
        p[NEWEST_AFTER_SENDING] = s.newestAfterSending
        writeBadgeProviders(p, s.badgeProviders)
        p[EMOTE_PROVIDERS] = s.emoteProviders.joinToString(",") { it.name }
        p[GLOBAL_EMOTES_OFF] = s.globalEmotesOff.joinToString(",") { it.name }
    }

    fun ownSevenTvStyle(p: Preferences) = OwnSevenTvStyle(
        allowedFor = p[OWN_SEVENTV_STYLE_ALLOWED].orEmpty(),
        decidedBy = p[OWN_SEVENTV_STYLE_DECIDED].orEmpty(),
        offForAll = p[OWN_SEVENTV_STYLE_FOR_OTHERS] == false,
    )

    fun writeOwnSevenTvStyle(p: MutablePreferences, style: OwnSevenTvStyle) {
        p[OWN_SEVENTV_STYLE_ALLOWED] = style.allowedFor
        p[OWN_SEVENTV_STYLE_DECIDED] = style.decidedBy
    }

    fun words(raw: String?): List<String> = raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    // Only a missing key means defaults; a list the user emptied stays empty.
    fun hosts(raw: String?): List<String> =
        raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: ImageLinks.DEFAULT_HOSTS

    fun specialMessagesOff(p: Preferences): Set<SpecialMessage> {
        val off = p[SPECIAL_MESSAGES_OFF].orEmpty().split(',')
            .mapNotNull { v -> SpecialMessage.entries.firstOrNull { it.name == v } }.toSet()
        return if (p[FIRST_MESSAGES] == false) off + SpecialMessage.FirstMessage else off
    }

    /** The bots turned off, so that one Chatter learns later starts turned on. */
    fun botCommandsOff(raw: String?): Set<Bot> =
        raw.orEmpty().split(',').mapNotNull { v -> Bot.entries.firstOrNull { it.name == v } }.toSet()

    /** The icon services turned off, so that one Chatter learns later starts turned on. */
    fun siteIconSourcesOff(raw: String?): Set<SiteIconSource> =
        raw.orEmpty().split(',').mapNotNull { v -> SiteIconSource.entries.firstOrNull { it.name == v } }.toSet()

    fun siteIconOrder(raw: String?): List<SiteIconSource> =
        SiteIconSource.ordered(raw.orEmpty().split(',').mapNotNull { v -> SiteIconSource.entries.firstOrNull { it.name == v } })

    fun postSites(raw: String?): Set<PostSite> =
        raw.orEmpty().split(',').mapNotNull { v -> PostSite.entries.firstOrNull { it.name == v } }.toSet()

    fun badgeProviders(p: Preferences): Set<BadgeProvider> {
        val all = BadgeProvider.entries.toSet()
        p[BADGE_PROVIDERS_OFF]?.let { return all - badgeProviderNames(it) }
        val on = p[BADGE_PROVIDERS] ?: return all
        return all - (BadgeProvider.BEFORE_FFZ - badgeProviderNames(on))
    }

    fun writeBadgeProviders(p: MutablePreferences, on: Set<BadgeProvider>) {
        p[BADGE_PROVIDERS_OFF] = (BadgeProvider.entries - on).joinToString(",") { it.name }
        p.remove(BADGE_PROVIDERS)
    }

    fun badgeProviderNames(raw: String): Set<BadgeProvider> =
        raw.split(',').mapNotNull { v -> BadgeProvider.entries.firstOrNull { it.name == v } }.toSet()

    fun emoteProviders(raw: String?): Set<EmoteProvider> = raw?.let(::emoteProviderNames) ?: EmoteProvider.entries.toSet()

    fun emoteProviderNames(raw: String): Set<EmoteProvider> =
        raw.split(',').mapNotNull { v -> EmoteProvider.entries.firstOrNull { it.name == v } }.toSet()

    val FONT_SIZE = floatPreferencesKey("font_size")
    val LINE_SPACING = stringPreferencesKey("line_spacing")
    val EMOTE_SIZE = stringPreferencesKey("emote_size")
    val TIMESTAMPS = booleanPreferencesKey("timestamps")
    val TIMESTAMP_FORMAT = stringPreferencesKey("timestamp_format")
    val NAME_STYLE = stringPreferencesKey("name_style")
    val LIMIT = intPreferencesKey("message_limit")
    val KEYWORDS = stringPreferencesKey("mention_keywords")
    val MUTE_KEYWORDS = stringPreferencesKey("mute_keywords")
    val ANIMATED = booleanPreferencesKey("animated_emotes")
    val SLOW_IDLE_EMOTES = booleanPreferencesKey("slow_idle_emotes")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
    val PURE_BLACK = booleanPreferencesKey("pure_black")
    val ALTERNATE_BG = booleanPreferencesKey("alternate_background")
    val MESSAGE_DIVIDERS = booleanPreferencesKey("message_dividers")
    val HIGHLIGHT_COLOR = intPreferencesKey("highlight_color")
    val LOAD_HISTORY = booleanPreferencesKey("load_history")
    val SMOOTH_SCROLLING = booleanPreferencesKey("smooth_scrolling")
    val EMOTES_ENABLED = booleanPreferencesKey("emotes_enabled")
    val ZERO_WIDTH = booleanPreferencesKey("zero_width_emotes")
    val UNLISTED_7TV = booleanPreferencesKey("show_unlisted_7tv")
    val SEVENTV_EVENTS = booleanPreferencesKey("seventv_events")
    val SEVENTV_PAINTS = booleanPreferencesKey("seventv_paints")
    /** The switch from when it counted for the whole app; only read, see [OwnSevenTvStyle.offForAll]. */
    val OWN_SEVENTV_STYLE_FOR_OTHERS = booleanPreferencesKey("own_seventv_style_for_others")
    val OWN_SEVENTV_STYLE_ALLOWED = stringSetPreferencesKey("own_seventv_style_allowed")
    val OWN_SEVENTV_STYLE_DECIDED = stringSetPreferencesKey("own_seventv_style_decided")
    val FFZ_CHANNEL_BADGES = booleanPreferencesKey("ffz_channel_badges")
    val FFZ_EFFECTS = booleanPreferencesKey("ffz_effects")
    val UNREAD_TITLE_BAR = booleanPreferencesKey("unread_title_bar")
    val CHANNEL_TABS = booleanPreferencesKey("channel_tabs")
    val EMOTE_SUGGESTIONS = booleanPreferencesKey("emote_suggestions")
    val TYPED_EMOTE_NAMES = stringPreferencesKey("typed_emote_names")
    val USER_SUGGESTIONS = booleanPreferencesKey("user_suggestions")
    val FORGIVE_TYPOS = booleanPreferencesKey("forgive_typos")
    val BOT_COMMANDS_OFF = stringPreferencesKey("bot_commands_off")
    val MENTION_WITH_AT = booleanPreferencesKey("mention_with_at")
    val BUILD_STRIPE = booleanPreferencesKey("build_stripe")
    val ALWAYS_COUNT_CHARACTERS = booleanPreferencesKey("always_count_characters")
    val CHAT_ABOVE_REPLY = booleanPreferencesKey("chat_above_reply")
    val READ_ONLY = booleanPreferencesKey("read_only")
    val SHOW_DELETED = booleanPreferencesKey("show_deleted")
    val DELETED_MESSAGES = stringPreferencesKey("deleted_messages")
    val SHOW_DELETED_WHERE_MOD = booleanPreferencesKey("show_deleted_where_mod")
    val UPDATE_CHECK = booleanPreferencesKey("update_check")
    val INLINE_IMAGES = booleanPreferencesKey("inline_images")
    val SHOW_GIFS = booleanPreferencesKey("show_gifs")
    val POST_SITES = stringPreferencesKey("post_sites")
    val BLUR_NSFW_POSTS = booleanPreferencesKey("blur_nsfw_posts")
    val FULL_LINKS = booleanPreferencesKey("full_links")
    val SITE_ICONS = booleanPreferencesKey("site_icons")
    val SITE_ICON_SOURCES_OFF = stringPreferencesKey("site_icon_sources_off")
    val SITE_ICON_ORDER = stringPreferencesKey("site_icon_order")
    val LINKS_IN_APP = booleanPreferencesKey("links_in_app")
    val POSTS_IN_THEIR_APP = booleanPreferencesKey("posts_in_their_app")
    val LINKS_FULL_SCREEN = booleanPreferencesKey("links_full_screen")
    val CHAT_ABOVE_LINKS = booleanPreferencesKey("chat_above_links")
    val USER_CARD_ATTACHMENTS = booleanPreferencesKey("user_card_attachments")
    val WHISPERS_IN_CHAT = booleanPreferencesKey("whispers_in_chat")
    val MISSED_MENTIONS_BUTTON = booleanPreferencesKey("missed_mentions_button")
    val MOBILE_DATA = stringPreferencesKey("mobile_data")
    val IMAGE_HOSTS = stringPreferencesKey("image_hosts")
    val UPLOADER = stringPreferencesKey("uploader")
    val REMOVE_PICTURE_INFO = booleanPreferencesKey("remove_picture_info")
    val SHRINK_PICTURES = booleanPreferencesKey("shrink_pictures")
    val RECENT_UPLOADS_KEPT = intPreferencesKey("recent_uploads_kept")
    val CAROUSEL_CHANNELS = booleanPreferencesKey("carousel_channels")
    val CHANNEL_ORDER = stringPreferencesKey("channel_order")
    val HAPTICS = booleanPreferencesKey("haptics")
    val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    val KEEP_SCREEN_ON_WHEN_QUIET = booleanPreferencesKey("keep_screen_on_when_quiet")
    val SEASONAL_APP_ICONS = booleanPreferencesKey("seasonal_app_icons")
    val BUBBLES = booleanPreferencesKey("chat_bubbles")
    val CLOSE_WITH_APP = booleanPreferencesKey("close_with_app")
    val LIVE_NOTIFICATIONS = booleanPreferencesKey("live_notifications")
    val READ_WHEN_WRITING_ELSEWHERE = booleanPreferencesKey("read_when_writing_elsewhere")
    val SENDER_AVATARS = booleanPreferencesKey("notification_sender_avatars")
    val EMOTE_PROVIDERS = stringPreferencesKey("emote_providers")
    val GLOBAL_EMOTES_OFF = stringPreferencesKey("global_emotes_off")
    // The ones turned on; read until the first change writes BADGE_PROVIDERS_OFF.
    val BADGE_PROVIDERS = stringPreferencesKey("badge_providers")
    // The ones turned off, so a provider added later starts on.
    val BADGE_PROVIDERS_OFF = stringPreferencesKey("badge_providers_off")
    val NAME_COLORS = stringPreferencesKey("name_colors")
    // First messages had a switch of their own; a false here still turns them off.
    val FIRST_MESSAGES = booleanPreferencesKey("highlight_first_messages")
    // The ones turned off, so a kind added later starts on.
    val SPECIAL_MESSAGES_OFF = stringPreferencesKey("special_messages_off")
    val MESSAGE_TAP = stringPreferencesKey("message_tap")
    val NAME_TAP = stringPreferencesKey("name_tap")
    val COPY_FIRST = booleanPreferencesKey("copy_first")
    val USER_CARD_BUTTONS_FIRST = booleanPreferencesKey("user_card_buttons_first")
    val CATCH_UP_SUMMARY = booleanPreferencesKey("catch_up_summary")
    val ASSISTANT_ACTIONS = booleanPreferencesKey("assistant_actions")
    val COLORFUL_CATEGORIES = booleanPreferencesKey("colorful_categories")
    val SEND_REPEATS = booleanPreferencesKey("send_repeats")
    val NEWEST_AFTER_SENDING = booleanPreferencesKey("newest_after_sending")
}
