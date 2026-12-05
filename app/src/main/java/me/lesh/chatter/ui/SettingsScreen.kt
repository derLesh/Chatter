package me.lesh.chatter.ui

import me.lesh.chatter.ui.recap.RecapFeatureCard
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.SideEffect
import me.lesh.chatter.ui.settings.EnterInOrder
import me.lesh.chatter.ui.settings.LocalPageEntrance
import me.lesh.chatter.ui.settings.PageEntrance
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.ui.chat.BuildStripe
import me.lesh.chatter.ui.chat.botName
import me.lesh.chatter.ui.chat.siteName
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.ui.changelog.ChangelogPage
import me.lesh.chatter.ui.channels.OfferUndoRemoval
import me.lesh.chatter.ui.settings.APP_ICON_TERMS
import me.lesh.chatter.ui.settings.AboutPage
import me.lesh.chatter.ui.settings.AccountPage
import me.lesh.chatter.ui.settings.AccountSummaryCard
import me.lesh.chatter.ui.settings.AppIconsPage
import me.lesh.chatter.ui.settings.AppearancePage
import me.lesh.chatter.ui.settings.BackupPage
import me.lesh.chatter.ui.settings.BrowserPage
import me.lesh.chatter.ui.settings.BetaPage
import me.lesh.chatter.ui.settings.BlockedUsersPage
import me.lesh.chatter.ui.settings.CategoryHue
import me.lesh.chatter.ui.settings.CategoryIcon
import me.lesh.chatter.ui.settings.DELETED_MESSAGES
import me.lesh.chatter.ui.settings.ChannelsPage
import me.lesh.chatter.ui.settings.CrashesPage
import me.lesh.chatter.ui.settings.CreditsPage
import me.lesh.chatter.ui.settings.DebugStatsPage
import me.lesh.chatter.ui.settings.DeveloperPage
import me.lesh.chatter.ui.settings.EmotesPage
import me.lesh.chatter.ui.settings.HiddenEmotesPage
import me.lesh.chatter.ui.settings.BotCommandsPage
import me.lesh.chatter.ui.settings.FiltersPage
import me.lesh.chatter.ui.settings.ImageHostsPage
import me.lesh.chatter.ui.settings.KeywordsPage
import me.lesh.chatter.ui.settings.LINE_SPACINGS
import me.lesh.chatter.ui.settings.LiveChannelsPage
import me.lesh.chatter.ui.settings.LogScreen
import me.lesh.chatter.ui.settings.LocalSettingsTarget
import me.lesh.chatter.ui.settings.ImageUploaderPage
import me.lesh.chatter.ui.settings.RecentUploadsPage
import me.lesh.chatter.ui.settings.MediaPage
import me.lesh.chatter.ui.settings.MessagesPage
import me.lesh.chatter.ui.settings.MOBILE_DATA
import me.lesh.chatter.ui.settings.NAME_STYLES
import me.lesh.chatter.ui.settings.NotificationsPage
import me.lesh.chatter.ui.settings.Provider
import me.lesh.chatter.ui.settings.ProviderPage
import me.lesh.chatter.ui.settings.PostSitePage
import me.lesh.chatter.ui.settings.PostsPage
import me.lesh.chatter.ui.settings.SPECIAL_MESSAGE_TITLES
import me.lesh.chatter.ui.settings.SpecialMessagesPage
import me.lesh.chatter.ui.settings.RuleEditorPage
import me.lesh.chatter.ui.settings.RulesPage
import me.lesh.chatter.ui.settings.SettingsGroup
import me.lesh.chatter.ui.settings.rememberNewCategories
import me.lesh.chatter.ui.settings.SettingsSearch
import me.lesh.chatter.ui.settings.StatsPage
import me.lesh.chatter.ui.settings.StoragePage
import me.lesh.chatter.ui.settings.SupportPage
import me.lesh.chatter.ui.settings.THEME_MODES
import me.lesh.chatter.ui.settings.TypingPage
import me.lesh.chatter.ui.settings.tileClickable
import me.lesh.chatter.ui.settings.transparentItem
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.update.UpdateCard
import me.lesh.chatter.ui.update.UpdatePage
import kotlinx.coroutines.launch
import java.time.LocalDate
import me.lesh.chatter.util.shownVersion

/** The headed groups the categories are listed in on the settings home. */
internal enum class SettingsSection(val title: Int) {
    Chat(R.string.settings_chat),
    Channels(R.string.settings_section_channels),
    Data(R.string.settings_section_data),
    App(R.string.app_name),
}

/**
 * Top level of the settings: categories that open a page, like Android's settings app. A category
 * without a [section] is reached another way.
 */
internal enum class SettingsPage(
    val title: Int,
    val summary: Int,
    val section: SettingsSection?,
    val icon: @Composable () -> ImageVector,
    val hue: CategoryHue? = null,
    /** The day of the release that brought it, for the "New" badge; older categories have none. */
    val released: LocalDate? = null,
) {
    Appearance(R.string.settings_appearance, R.string.settings_appearance_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_palette) }, CategoryHue.Pink),
    Messages(R.string.settings_messages, R.string.settings_messages_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_chat) }, CategoryHue.Blue),
    Media(R.string.settings_media, R.string.settings_media_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_image) }, CategoryHue.Green),
    Posts(R.string.settings_posts, R.string.settings_posts_summary, SettingsSection.Chat, { Icons.Default.Share }, CategoryHue.Sky),
    Browser(R.string.settings_browser, R.string.settings_browser_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_language) }, CategoryHue.Indigo, released = LocalDate.of(2026, 11, 23)),
    Typing(R.string.settings_typing, R.string.settings_typing_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_keyboard) }, CategoryHue.Orange),
    Emotes(R.string.settings_emotes, R.string.settings_emotes_summary, SettingsSection.Chat, { Icons.Default.Face }, CategoryHue.Amber),
    Filters(R.string.settings_filters, R.string.settings_filters_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_filter_list) }, CategoryHue.Purple),
    Channels(R.string.settings_channels, R.string.settings_channels_summary, SettingsSection.Channels, { Icons.Default.Person }, CategoryHue.Teal),
    Notifications(R.string.settings_notifications, R.string.settings_notifications_summary, SettingsSection.Channels, { Icons.Default.Notifications }, CategoryHue.Red),
    Stats(R.string.settings_stats, R.string.settings_stats_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_bar_chart) }, CategoryHue.Indigo),
    Storage(R.string.settings_storage, R.string.settings_storage_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_storage) }, CategoryHue.Gray),
    Backup(R.string.settings_group_backup, R.string.settings_backup_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_backup) }, CategoryHue.Sky),
    /** Only in the build people install themselves; see SPONSOR_LINK in build.gradle.kts. */
    /** What is new and not finished; marked as beta wherever it shows. */
    Beta(R.string.settings_beta, R.string.settings_beta_summary, SettingsSection.App, { drawableIcon(R.drawable.ic_science) }, CategoryHue.Lime),
    Support(R.string.settings_support, R.string.settings_support_summary, SettingsSection.App, { Icons.Default.Favorite }, CategoryHue.Pink),
    About(R.string.settings_about, R.string.settings_about_summary, SettingsSection.App, { Icons.Default.Info }, CategoryHue.Gray),
    /** Only in debug builds. */
    Developer(R.string.settings_developer, R.string.settings_developer_summary, SettingsSection.App, { Icons.Default.Build }, CategoryHue.Gray),
    /** Opened from the profile card above the sections. */
    Account(R.string.settings_account, R.string.settings_account_summary, null, { Icons.Default.AccountCircle }),
    ;

    val inThisBuild: Boolean get() = when (this) {
        Support -> BuildConfig.SPONSOR_LINK
        Developer -> BuildConfig.DEBUG
        else -> true
    }

    fun shown(settings: Settings): Boolean = inThisBuild
}

@Composable
private fun drawableIcon(id: Int) = ImageVector.vectorResource(id)

/** A page opened from within a category. */
internal enum class SettingsSubPage(val title: Int) {
    BlockedUsers(R.string.settings_blocked_users),
    MentionKeywords(R.string.settings_keywords),
    MuteKeywords(R.string.settings_mute_keywords),
    ImageHosts(R.string.settings_image_hosts),
    ImageUploader(R.string.settings_uploader),
    RecentUploads(R.string.settings_recent_uploads),
    HiddenEmotes(R.string.settings_hidden_emotes),
    ProviderTwitch(R.string.settings_provider_twitch),
    ProviderSevenTv(R.string.settings_provider_seventv),
    ProviderBttv(R.string.settings_provider_bttv),
    ProviderFfz(R.string.settings_provider_ffz),
    ProviderChatterino(R.string.settings_provider_chatterino),
    ProviderChatter(R.string.settings_provider_chatter),
    PostsX(R.string.post_site_x),
    PostsBluesky(R.string.post_site_bluesky),
    PostsYouTube(R.string.post_site_youtube),
    PostsTwitch(R.string.post_site_twitch),
    PostsSevenTv(R.string.post_site_seventv),
    SpecialMessages(R.string.settings_special_messages),
    BotCommands(R.string.settings_bot_commands),
    AppIcons(R.string.settings_app_icon),
    LiveChannels(R.string.settings_live_channels),
    Rules(R.string.settings_rules),
    Changelog(R.string.settings_changelog),
    Update(R.string.update_page_title),
    Credits(R.string.settings_credits),
    DebugStats(R.string.debug_stats),
    Log(R.string.debug_log),
    Crashes(R.string.crashes_title),
}

/** Where a setting is: its page and, if it has one, the heading it is under or the sub-page it is on. */
private class SearchPlace(val page: SettingsPage, val group: Int? = null)

/**
 * One searchable setting: its title, its place, and other terms it may be found by. [key] is the
 * tile or group it opens at; null for a page itself.
 */
private class SearchEntry(
    val title: Int,
    val place: SearchPlace,
    val hint: Int? = null,
    val also: List<Int> = emptyList(),
    val key: Int? = title,
    val shownWhen: ShownWhen? = null,
) {
    val page: SettingsPage get() = place.page
}

/**
 * A setting that only shows while the setting at [key] is as [met] says; [met] also gets whether
 * the app is dark. While it is hidden, the search opens at that setting instead.
 */
private class ShownWhen(val key: Int, val met: (Settings, Boolean) -> Boolean)

private val unlessReadOnly = ShownWhen(R.string.settings_read_only) { s, _ -> !s.readOnly }

/** What each site's page sets; a search for one finds the sites, whose pages have it. */
private val POST_PART_TERMS = listOf(
    R.string.settings_post_compact, R.string.settings_post_avatar, R.string.settings_post_channel_picture,
    R.string.settings_post_date, R.string.settings_post_text, R.string.settings_post_title, R.string.settings_post_media,
    R.string.settings_post_thumbnail, R.string.settings_post_picture_size, R.string.settings_post_counts, R.string.settings_post_views,
)

/**
 * Everything the search finds, in page order. A setting is found by its tile key
 * (`item(R.string.x)`), so a new searchable setting needs the key on its tile and a line here.
 */
private val SEARCH_INDEX: List<SearchEntry> by lazy {
    buildList {
        // The channel list has no tiles to open at, so its actions find the page.
        val channelActions = listOf(R.string.add_channel, R.string.rename_channel, R.string.combine_channels)
        SettingsPage.entries.filter { it.inThisBuild }.forEach { page ->
            val also = if (page == SettingsPage.Channels) channelActions else emptyList()
            add(SearchEntry(page.title, SearchPlace(page), page.summary, also, key = null))
        }
        val colors = SearchPlace(SettingsPage.Appearance, R.string.settings_group_colors)
        add(SearchEntry(R.string.settings_theme, colors, also = THEME_MODES.map { it.second } + R.string.search_also_theme))
        add(SearchEntry(R.string.settings_dynamic_color, colors, R.string.settings_dynamic_color_hint, also = listOf(R.string.search_also_dynamic_color)))
        add(SearchEntry(R.string.settings_pure_black, colors, R.string.settings_pure_black_hint, shownWhen = ShownWhen(R.string.settings_theme) { _, dark -> dark }))
        add(SearchEntry(R.string.settings_highlight_color, colors, R.string.settings_highlight_color_hint, also = listOf(R.string.search_also_highlight_color)))
        add(SearchEntry(R.string.settings_name_colors, colors, R.string.settings_name_colors_hint))
        val appearance = SearchPlace(SettingsPage.Appearance)
        add(SearchEntry(R.string.settings_app_icon, appearance, also = APP_ICON_TERMS))
        val chatText = SearchPlace(SettingsPage.Appearance, R.string.settings_group_text)
        add(SearchEntry(R.string.settings_font_size, chatText, also = listOf(R.string.search_also_font_size)))
        add(SearchEntry(R.string.settings_line_spacing, chatText, also = LINE_SPACINGS.map { it.second }))
        add(SearchEntry(R.string.settings_emote_size, chatText))
        add(SearchEntry(R.string.settings_message_dividers, chatText))
        add(SearchEntry(R.string.settings_alternate_background, chatText, R.string.settings_alternate_background_hint))
        add(SearchEntry(R.string.settings_timestamps, chatText))
        add(SearchEntry(R.string.settings_name_style, chatText, also = NAME_STYLES.map { it.second }))
        val inChat = SearchPlace(SettingsPage.Messages, R.string.settings_group_in_chat)
        add(SearchEntry(R.string.settings_smooth_scrolling, inChat, R.string.settings_smooth_scrolling_hint))
        add(SearchEntry(R.string.settings_deleted_messages, inChat, also = DELETED_MESSAGES.map { it.second }))
        add(SearchEntry(R.string.settings_special_messages, inChat, also = SPECIAL_MESSAGE_TITLES.map { it.second }))
        val history = SearchPlace(SettingsPage.Messages, R.string.settings_group_history)
        add(SearchEntry(R.string.settings_message_limit, history))
        add(SearchEntry(R.string.settings_load_history, history, R.string.settings_load_history_hint))
        val controls = SearchPlace(SettingsPage.Messages, R.string.settings_group_controls)
        add(SearchEntry(R.string.settings_message_tap, controls))
        add(SearchEntry(R.string.settings_name_tap, controls))
        val userCard = SearchPlace(SettingsPage.Messages, R.string.settings_group_user_card)
        add(SearchEntry(R.string.settings_user_card_buttons_first, userCard, R.string.settings_user_card_buttons_first_hint))
        add(SearchEntry(R.string.settings_copy_first, userCard))
        add(SearchEntry(R.string.settings_user_card_attachments, userCard, R.string.settings_user_card_attachments_hint))
        val screen = SearchPlace(SettingsPage.Messages, R.string.settings_group_screen)
        add(SearchEntry(R.string.settings_keep_screen_on, screen, R.string.settings_keep_screen_on_hint))
        add(SearchEntry(R.string.settings_keep_screen_on_when_quiet, screen, R.string.settings_keep_screen_on_when_quiet_hint, shownWhen = ShownWhen(R.string.settings_keep_screen_on) { s, _ -> s.keepScreenOn }))
        val media = SearchPlace(SettingsPage.Media)
        add(SearchEntry(R.string.settings_inline_images, media, R.string.settings_media_note))
        add(SearchEntry(R.string.settings_image_hosts, media))
        add(SearchEntry(R.string.settings_show_gifs, media, R.string.settings_show_gifs_hint, also = listOf(R.string.settings_media_note)))
        add(SearchEntry(R.string.settings_full_links, media, R.string.settings_full_links_hint))
        add(SearchEntry(R.string.settings_group_send_pictures, media))
        val sendPictures = SearchPlace(SettingsPage.Media, R.string.settings_group_send_pictures)
        add(SearchEntry(R.string.settings_uploader, sendPictures, R.string.settings_uploader_hint, also = listOf(R.string.uploader_add, R.string.uploader_info_key)))
        add(SearchEntry(R.string.settings_recent_uploads, sendPictures, R.string.uploads_kept))
        // On the uploader's own page, so it opens at its entry.
        add(SearchEntry(R.string.settings_remove_picture_info, SearchPlace(SettingsPage.Media, R.string.settings_uploader), R.string.settings_remove_picture_info_hint, also = listOf(R.string.search_also_exif), key = R.string.settings_uploader))
        val posts = SearchPlace(SettingsPage.Posts)
        PostSite.entries.forEach { add(SearchEntry(siteName(it), posts, also = POST_PART_TERMS)) }
        add(SearchEntry(R.string.settings_seventv_login, SearchPlace(SettingsPage.Posts, siteName(PostSite.SevenTv)), R.string.settings_seventv_login_hint, key = siteName(PostSite.SevenTv)))
        add(SearchEntry(R.string.settings_blur_nsfw_posts, SearchPlace(SettingsPage.Posts, R.string.settings_group_post_all), R.string.settings_blur_nsfw_posts_hint))
        val browser = SearchPlace(SettingsPage.Browser)
        add(SearchEntry(R.string.settings_links_in_app, browser, R.string.settings_links_in_app_hint, also = listOf(R.string.search_also_custom_tabs)))
        add(SearchEntry(R.string.settings_links_full_screen, browser, R.string.settings_links_full_screen_hint, shownWhen = ShownWhen(R.string.settings_links_in_app) { s, _ -> s.linksInApp }))
        add(SearchEntry(R.string.settings_chat_above_links, browser, R.string.settings_chat_above_links_hint, shownWhen = ShownWhen(R.string.settings_links_full_screen) { s, _ -> s.linksInApp && !s.linksFullScreen }))
        add(SearchEntry(R.string.settings_posts_in_their_app, browser, R.string.settings_posts_in_their_app_hint, shownWhen = ShownWhen(R.string.settings_links_in_app) { s, _ -> s.linksInApp }))
        val typing = SearchPlace(SettingsPage.Typing)
        add(SearchEntry(R.string.settings_read_only, typing, R.string.settings_read_only_hint))
        val suggestions = SearchPlace(SettingsPage.Typing, R.string.settings_group_suggestions)
        add(SearchEntry(R.string.settings_emote_suggestions, suggestions, R.string.settings_emote_suggestions_hint, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_user_suggestions, suggestions, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_bot_commands, suggestions, R.string.settings_bot_commands_hint, also = Bot.entries.map(::botName), shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_mention_with_at, suggestions, shownWhen = unlessReadOnly))
        val input = SearchPlace(SettingsPage.Typing, R.string.settings_group_input)
        if (BuildStripe.offered) add(SearchEntry(R.string.settings_build_stripe, input, R.string.settings_build_stripe_hint, shownWhen = unlessReadOnly))
        val sending = SearchPlace(SettingsPage.Typing, R.string.settings_group_sending)
        add(SearchEntry(R.string.settings_send_repeats, sending, R.string.settings_send_repeats_hint))
        val emotes = SearchPlace(SettingsPage.Emotes, R.string.settings_group_emotes)
        add(SearchEntry(R.string.settings_emotes_enabled, emotes, R.string.settings_emotes_new_messages_hint))
        add(SearchEntry(R.string.settings_animated_emotes, emotes))
        add(SearchEntry(R.string.settings_slow_idle_emotes, emotes, R.string.settings_slow_idle_emotes_hint, shownWhen = ShownWhen(R.string.settings_animated_emotes) { s, _ -> s.animatedEmotes }))
        add(SearchEntry(R.string.settings_zero_width, emotes, R.string.settings_zero_width_hint))
        add(SearchEntry(R.string.settings_hidden_emotes, emotes, R.string.settings_hidden_emotes_hint))
        add(SearchEntry(R.string.settings_providers, SearchPlace(SettingsPage.Emotes), also = Provider.entries.map { it.title }))
        val providers = SearchPlace(SettingsPage.Emotes, R.string.settings_providers)
        Provider.entries.forEach { add(SearchEntry(it.title, providers)) }
        add(SearchEntry(R.string.settings_provider_global_emotes, providers, R.string.settings_provider_global_emotes_hint, key = R.string.settings_providers))
        // On a provider's own page, so they open at its entry.
        fun onPageOf(provider: Int) = SearchPlace(SettingsPage.Emotes, provider)
        val twitch = R.string.settings_provider_twitch
        add(SearchEntry(R.string.settings_badge_kinds, onPageOf(twitch), key = twitch))
        val ffz = R.string.settings_provider_ffz
        add(SearchEntry(R.string.settings_ffz_channel_badges, onPageOf(ffz), R.string.settings_ffz_channel_badges_hint, key = ffz))
        add(SearchEntry(R.string.settings_ffz_effects, onPageOf(ffz), R.string.settings_ffz_effects_hint, key = ffz))
        val sevenTv = R.string.settings_provider_seventv
        add(SearchEntry(R.string.settings_unlisted_7tv, onPageOf(sevenTv), key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_events, onPageOf(sevenTv), R.string.settings_seventv_events_hint, key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_paints, onPageOf(sevenTv), R.string.settings_seventv_paints_hint, key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_own_style, onPageOf(sevenTv), R.string.settings_seventv_own_style_hint, key = sevenTv))
        val filters = SearchPlace(SettingsPage.Filters)
        add(SearchEntry(R.string.settings_mute_keywords, filters, R.string.settings_mute_keywords_summary, also = listOf(R.string.search_also_mute_keywords)))
        add(SearchEntry(R.string.settings_rules, filters, R.string.settings_rules_summary, also = listOf(R.string.rule_regex, R.string.search_also_rules)))
        add(SearchEntry(R.string.settings_blocked_users, filters))
        val mentions = SearchPlace(SettingsPage.Notifications, R.string.settings_group_mentions)
        add(SearchEntry(R.string.settings_keywords, mentions, R.string.settings_keywords_summary))
        add(SearchEntry(R.string.settings_sender_avatars, mentions, R.string.settings_sender_avatars_hint))
        add(SearchEntry(R.string.settings_haptics, mentions, R.string.settings_haptics_hint))
        add(SearchEntry(R.string.settings_system_notifications, mentions, R.string.settings_notifications_hint))
        add(SearchEntry(R.string.settings_bubbles, mentions, R.string.settings_bubbles_hint))
        val live = SearchPlace(SettingsPage.Notifications, R.string.settings_group_live)
        add(SearchEntry(R.string.settings_live_notifications, live, R.string.settings_live_notifications_hint))
        add(SearchEntry(R.string.settings_live_channels, live, R.string.settings_live_channels_summary, shownWhen = ShownWhen(R.string.settings_live_notifications) { s, _ -> s.liveNotifications }))
        val switching = SearchPlace(SettingsPage.Channels, R.string.settings_group_switching_channels)
        add(SearchEntry(R.string.settings_channel_tabs, switching, R.string.settings_channel_tabs_hint))
        add(SearchEntry(R.string.settings_unread_title_bar, switching, R.string.settings_unread_title_bar_hint))
        add(SearchEntry(R.string.settings_carousel, switching, R.string.settings_carousel_hint))
        add(SearchEntry(R.string.settings_stats_reset, SearchPlace(SettingsPage.Stats), R.string.settings_stats_reset_hint))
        val storage = SearchPlace(SettingsPage.Storage)
        add(SearchEntry(R.string.storage_group, storage, also = listOf(R.string.storage_images, R.string.storage_emote_lists)))
        add(SearchEntry(R.string.storage_clear_cache, SearchPlace(SettingsPage.Storage, R.string.storage_group), R.string.storage_clear_cache_hint))
        add(SearchEntry(R.string.settings_stats_group_data, storage, also = listOf(R.string.settings_stats_data_background)))
        val dataUsed = SearchPlace(SettingsPage.Storage, R.string.settings_stats_group_data)
        add(SearchEntry(R.string.settings_mobile_data, dataUsed, R.string.settings_mobile_data_hint, also = MOBILE_DATA.map { it.second }))
        add(SearchEntry(R.string.settings_close_with_app, dataUsed, R.string.settings_close_with_app_hint))
        val backup = SearchPlace(SettingsPage.Backup)
        add(SearchEntry(R.string.backup_last, backup))
        add(SearchEntry(R.string.backup_export, backup, R.string.backup_export_hint))
        add(SearchEntry(R.string.backup_import, backup, R.string.backup_import_hint))
        val account = SearchPlace(SettingsPage.Account)
        add(SearchEntry(R.string.settings_group_accounts, account, also = listOf(R.string.account_add_short)))
        add(SearchEntry(R.string.logout, account))
        val labs = SearchPlace(SettingsPage.Beta)
        add(SearchEntry(R.string.settings_catch_up, labs, R.string.settings_catch_up_hint))
        add(SearchEntry(R.string.settings_colorful_categories, labs, R.string.settings_colorful_categories_hint))
        if (BuildConfig.ASSISTANT_ACCESS) add(SearchEntry(R.string.settings_assistant, labs, R.string.settings_assistant_hint))
        val about = SearchPlace(SettingsPage.About)
        add(SearchEntry(R.string.settings_changelog, about, R.string.settings_changelog_summary))
        add(SearchEntry(R.string.settings_source_code, about, R.string.settings_source_code_summary))
        val problems = SearchPlace(SettingsPage.About, R.string.settings_problems)
        add(SearchEntry(R.string.settings_report_issue, problems, R.string.settings_report_issue_summary))
        add(SearchEntry(R.string.crashes_title, problems))
        add(SearchEntry(R.string.debug_log, problems))
        add(SearchEntry(R.string.settings_security, about, R.string.settings_security_summary))
        add(SearchEntry(R.string.settings_privacy, about, R.string.settings_privacy_summary))
        add(SearchEntry(R.string.settings_credits, about, R.string.settings_credits_summary))
        // Only the GitHub APK has this switch.
        if (BuildConfig.UPDATE_CHECK) add(SearchEntry(R.string.settings_update_check, about, R.string.settings_update_check_hint))
        if (BuildConfig.DEBUG) {
            val developer = SearchPlace(SettingsPage.Developer)
            add(SearchEntry(R.string.settings_show_onboarding, developer, R.string.settings_show_onboarding_hint))
            add(SearchEntry(R.string.debug_stats, developer, R.string.debug_stats_hint))
            add(SearchEntry(R.string.settings_show_recap, developer, R.string.settings_show_recap_hint))
        }
    }
}

private data class SearchResult(val entry: SearchEntry, val title: String, val subtitle: String)

/**
 * Twitch's login page over the settings. [signedOut] starts without Twitch's session, needed for
 * adding an account but not for logging the active one in again.
 */
private data class TwitchLogin(val url: String, val signedOut: Boolean)

/** [SettingsPlace.rule] while a rule is being written that is not saved yet. */
private const val NEW_RULE = ""

/** The current position in the settings: search, category, sub-page, rule editor. */
private data class SettingsPlace(
    val page: SettingsPage? = null,
    val subPage: SettingsSubPage? = null,
    /** The search is open; a category opened from it returns to it. */
    val searching: Boolean = false,
    /** The id of the rule in the editor, or [NEW_RULE]. */
    val rule: String? = null,
) {
    val isHomeOrSearch: Boolean get() = page == null && subPage == null && rule == null

    /** Decides whether a transition goes forward or back. */
    val depth: Int get() = listOf(searching, page != null, subPage != null, rule != null).count { it }

    /** Names the place's saved state, such as how far it is scrolled. */
    val key: String get() = "${page?.name}/${subPage?.name}/$searching/$rule"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var subPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    var rule by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // The setting a search result opened, highlighted until the page is left.
    var target by rememberSaveable { mutableStateOf<Int?>(null) }
    // Twitch's login page over the settings, while adding an account or logging in again.
    var addAccount by remember { mutableStateOf<TwitchLogin?>(null) }
    var addFailed by remember { mutableStateOf<String?>(null) }
    var addWithToken by rememberSaveable { mutableStateOf(false) }
    // A login from the website takes over from the token screen.
    val linkedLogin by vm.linkedLogin.collectAsStateWithLifecycle()
    LaunchedEffect(linkedLogin != null) { if (linkedLogin != null) addWithToken = false }
    // A page another screen asked for; back from it returns there instead of to its category.
    var openedFor by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    val requested by vm.requestedSettingsPage.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        val wanted = requested ?: return@LaunchedEffect
        page = SettingsPage.Media
        subPage = wanted
        openedFor = wanted
        vm.requestedSettingsPage.value = null
    }
    // AppRoot opened the settings for this link and leaves the page to them.
    val devLink by vm.requestedDevLink.collectAsStateWithLifecycle()
    LaunchedEffect(devLink) {
        val link = devLink as? DevLink.Settings ?: return@LaunchedEffect
        searching = false
        rule = null
        target = null
        openedFor = null
        page = link.page
        subPage = link.subPage
        vm.requestedDevLink.value = null
    }
    val goBack = {
        when {
            addWithToken -> addWithToken = false
            addAccount != null -> addAccount = null
            rule != null -> rule = null
            subPage != null && subPage == openedFor -> {
                openedFor = null
                onBack()
            }
            subPage != null -> subPage = null
            page != null -> {
                page = null
                target = null
            }
            searching -> searching = false
            else -> onBack()
        }
    }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val dark = isAppInDarkTheme()
    val auth by vm.authState.collectAsStateWithLifecycle()
    val update by vm.availableUpdate.collectAsStateWithLifecycle()
    val recap by vm.featuredRecap.collectAsStateWithLifecycle()
    val openedNewCategories by vm.openedNewCategories.collectAsStateWithLifecycle()
    val newCategories = rememberNewCategories(openedNewCategories)
    LaunchedEffect(page) { page?.takeIf { it.released != null }?.let { vm.markNewCategoryOpened(it.name) } }
    val scope = rememberCoroutineScope()
    // Not context.resources, which does not follow a language change.
    val resources = LocalResources.current
    // The card on top shows what is stored right away; this only updates it now and then.
    LaunchedEffect(Unit) { vm.refreshAccounts() }
    // The channel page can remove channels and offers undo like the chat does.
    val snackbar = remember { SnackbarHostState() }
    OfferUndoRemoval(vm, snackbar)
    // The chat shows these while it is on screen; here the settings do, such as for a list that is full.
    LaunchedEffect(resources) {
        vm.messages.collect { message ->
            snackbar.showPill(
                message.fill
                    ?.let { fill -> PillContent.filled(fill, message.tone) { resources.getString(message.text, it) } }
                    ?: PillContent(resources.getString(message.text), message.tone),
            )
        }
    }

    // Nothing to answer, so a pill like other failures rather than a sheet with a question.
    addFailed?.let { error ->
        val text = stringResource(R.string.login_failed, error)
        LaunchedEffect(error) {
            snackbar.showPill(text, PillTone.Error)
            addFailed = null
        }
    }

    addAccount?.let { login ->
        NavigationBackHandler(
            state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
            onBackCompleted = { addAccount = null },
        )
        LoginWebView(login.url, Modifier.fillMaxSize().safeDrawingPadding(), signedOut = login.signedOut) { redirect ->
            scope.launch {
                val result = vm.handleRedirect(redirect) ?: return@launch
                addAccount = null
                addFailed = result.exceptionOrNull()?.let { it.message ?: it.toString() }
            }
        }
        return
    }

    if (addWithToken) {
        TokenLoginScreen(vm, onBack = { addWithToken = false }, onLoggedIn = { addWithToken = false })
        return
    }

    val place = SettingsPlace(page, subPage, searching, rule)
    LaunchedEffect(place) {
        val where = listOfNotNull(page?.name, subPage?.name, "rule editor".takeIf { rule != null }, "search".takeIf { searching })
        AppLog.d("Screen", "Settings: ${where.joinToString(" → ").ifEmpty { "home" }}")
    }
    // One step up. From the category list, leaving the settings is animated by the parent screen.
    val backTo = when {
        rule != null -> place.copy(rule = null)
        subPage != null -> place.copy(subPage = null)
        page != null -> place.copy(page = null)
        searching -> place.copy(searching = false)
        else -> null
    }
    // A page keeps how far it is scrolled while a page opened from it is shown, and is back at the
    // top when opened again: going back or sideways forgets the page left.
    val pageStates = rememberSaveableStateHolder()
    val left = remember { arrayOf(place) }
    LaunchedEffect(place) {
        if (place.depth <= left[0].depth && place != left[0]) pageStates.removeState(left[0].key)
        left[0] = place
    }
    // The home comes in group by group as the settings open; later it is simply there.
    val opening = remember { booleanArrayOf(true) }
    SideEffect { opening[0] = false }
    SharedTransitionLayout {
    rememberPredictiveTransition(place, backTo, onBack = goBack, label = "settings-page").AnimatedContent(
        transitionSpec = {
            // The search opens in place: its field grows into the bar while the rest fades.
            if (targetState.isHomeOrSearch && initialState.isHomeOrSearch) {
                fadeIn(tween(durationMillis = 220, delayMillis = 60)) togetherWith fadeOut(tween(durationMillis = 120))
            } else {
                slideBetweenScreens(forward = targetState.depth > initialState.depth)
            }
        },
    ) { shownPlace ->
        val (current, currentSub, currentSearching, currentRule) = shownPlace
        val searchBar = Modifier.sharedBounds(
            rememberSharedContentState(SEARCH_BAR),
            animatedVisibilityScope = this,
            // The old label is gone before the new one shows, so the two never sit on each other.
            enter = fadeIn(tween(durationMillis = 120, delayMillis = 80)),
            exit = fadeOut(tween(durationMillis = 60)),
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(CircleShape),
        )
        // Full screen with its own bars, so as much of the log as possible fits.
        if (currentSub == SettingsSubPage.Log) {
            LogScreen(vm, onBack = goBack)
            return@AnimatedContent
        }
        if (currentRule != null) {
            // Looked up once; the editor keeps its own copy from then on.
            val editing = remember(currentRule) { vm.rules.value.find { it.id == currentRule } }
            RuleEditorPage(
                rule = editing,
                savedRules = vm.rules.collectAsStateWithLifecycle().value,
                loadedMessages = vm::messagesToTryRulesOn,
                onSave = {
                    vm.saveRule(it)
                    goBack()
                },
                onBack = goBack,
            )
            return@AnimatedContent
        }
        if (current == null && currentSearching) {
            SearchPage(
                modifier = searchBar,
                colorful = settings.colorfulCategories,
                query = query,
                onQuery = { query = it },
                onOpen = { entry ->
                    page = entry.page
                    target = entry.shownWhen?.takeUnless { it.met(settings, dark) }?.key ?: entry.key
                },
                onBack = goBack,
            )
            return@AnimatedContent
        }
        // The about page shows its own icon and name, so no title bar heading.
        val title = when {
            currentSub != null -> currentSub.title
            current == SettingsPage.About -> null
            else -> current?.title ?: R.string.settings
        }
        // The search field scrolls away with the home; the collapsed bar then offers it as an icon.
        val onSearch = if (current == null && currentSub == null) ({ searching = true }) else null
        pageStates.SaveableStateProvider(shownPlace.key) {
        SettingsPageScaffold(
            title = title,
            onBack = goBack,
            onSearch = onSearch,
            snackbar = snackbar,
            enterInOrder = opening[0] && current == null && currentSub == null,
        ) {
          CompositionLocalProvider(LocalSettingsTarget provides target.takeIf { currentSub == null }) {
            when (currentSub) {
                SettingsSubPage.BlockedUsers -> BlockedUsersPage(vm)
                SettingsSubPage.MentionKeywords -> KeywordsPage(
                    words = settings.mentionKeywords,
                    emptyText = R.string.keywords_none,
                    hint = R.string.settings_keywords_hint,
                    addTitle = R.string.keyword_add_mention,
                    onAdd = vm::addMentionKeyword,
                    onRemove = vm::removeMentionKeyword,
                )
                SettingsSubPage.MuteKeywords -> KeywordsPage(
                    words = settings.muteKeywords,
                    emptyText = R.string.mute_keywords_none,
                    hint = R.string.settings_mute_keywords_hint,
                    addTitle = R.string.keyword_add_mute,
                    onAdd = vm::addMuteKeyword,
                    onRemove = vm::removeMuteKeyword,
                )
                SettingsSubPage.ImageHosts -> ImageHostsPage(settings.imageHosts, vm)
                SettingsSubPage.ImageUploader -> ImageUploaderPage(settings, vm)
                SettingsSubPage.RecentUploads -> RecentUploadsPage(vm)
                SettingsSubPage.HiddenEmotes -> HiddenEmotesPage(vm)
                SettingsSubPage.ProviderTwitch -> ProviderPage(Provider.Twitch, settings, vm)
                SettingsSubPage.ProviderSevenTv -> ProviderPage(Provider.SevenTv, settings, vm)
                SettingsSubPage.ProviderBttv -> ProviderPage(Provider.Bttv, settings, vm)
                SettingsSubPage.ProviderFfz -> ProviderPage(Provider.Ffz, settings, vm)
                SettingsSubPage.ProviderChatterino -> ProviderPage(Provider.Chatterino, settings, vm)
                SettingsSubPage.ProviderChatter -> ProviderPage(Provider.Chatter, settings, vm)
                SettingsSubPage.PostsX -> PostSitePage(PostSite.X, settings, vm)
                SettingsSubPage.PostsBluesky -> PostSitePage(PostSite.Bluesky, settings, vm)
                SettingsSubPage.PostsYouTube -> PostSitePage(PostSite.YouTube, settings, vm)
                SettingsSubPage.PostsTwitch -> PostSitePage(PostSite.Twitch, settings, vm)
                SettingsSubPage.PostsSevenTv -> PostSitePage(PostSite.SevenTv, settings, vm)
                SettingsSubPage.SpecialMessages -> SpecialMessagesPage(settings, vm)
                SettingsSubPage.BotCommands -> BotCommandsPage(settings, vm)
                SettingsSubPage.AppIcons -> AppIconsPage(settings, vm)
                SettingsSubPage.LiveChannels -> LiveChannelsPage(vm)
                SettingsSubPage.Rules -> RulesPage(vm) { rule = it?.id ?: NEW_RULE }
                SettingsSubPage.Credits -> CreditsPage()
                SettingsSubPage.DebugStats -> DebugStatsPage(vm)
                SettingsSubPage.Crashes -> CrashesPage(vm)
                // Shown above, outside this scaffold.
                SettingsSubPage.Log -> Unit
                SettingsSubPage.Changelog -> {
                    val releases by vm.releases.collectAsStateWithLifecycle()
                    ChangelogPage(releases, BuildConfig.VERSION_NAME)
                }
                // Gone once the new version is installed.
                SettingsSubPage.Update -> update?.let { UpdatePage(it) }
                null -> when (current) {
                    null -> {
                        EnterInOrder { SearchField(searchBar) { searching = true } }
                        EnterInOrder { AccountSummaryCard(auth, vm.imageLoader) { page = SettingsPage.Account } }
                        recap?.takeIf { !it.hidden }?.let { shown ->
                            EnterInOrder {
                                RecapFeatureCard(shown.year, onOpen = { vm.openRecap(shown.year) }, onHide = {
                                    vm.hideRecapCard(shown.year)
                                    scope.launch {
                                        val result = snackbar.showPill(
                                            PillContent(resources.getString(R.string.recap_hidden), PillTone.Plain),
                                            actionLabel = resources.getString(R.string.open),
                                        )
                                        if (result == SnackbarResult.ActionPerformed) page = SettingsPage.Stats
                                    }
                                })
                            }
                        }
                        update?.let { EnterInOrder { UpdateCard(it, shownVersion) { subPage = SettingsSubPage.Update } } }
                        Home(settings, newCategories) { page = it }
                    }
                    SettingsPage.Appearance -> AppearancePage(settings, vm) { subPage = it }
                    SettingsPage.Messages -> MessagesPage(settings, vm) { subPage = it }
                    SettingsPage.Media -> MediaPage(settings, vm) { subPage = it }
                    SettingsPage.Posts -> PostsPage(settings, vm) { subPage = it }
                    SettingsPage.Browser -> BrowserPage(settings, vm)
                    SettingsPage.Typing -> TypingPage(settings, vm) { subPage = it }
                    SettingsPage.Emotes -> EmotesPage(settings, vm) { subPage = it }
                    SettingsPage.Filters -> FiltersPage(settings, vm) { subPage = it }
                    SettingsPage.Notifications -> NotificationsPage(settings, vm) { subPage = it }
                    SettingsPage.Channels -> ChannelsPage(vm, settings)
                    SettingsPage.Stats -> StatsPage(vm) { page = SettingsPage.Channels }
                    SettingsPage.Storage -> StoragePage(settings, vm)
                    SettingsPage.Backup -> BackupPage(vm)
                    SettingsPage.Account -> AccountPage(
                        vm,
                        onAddAccount = { addAccount = TwitchLogin(vm.addAccountUrl(), signedOut = true) },
                        onAddAccountWithToken = { addWithToken = true },
                        // Same account: Twitch's session can stay, it only asks to grant the rest.
                        onReauthorize = { addAccount = TwitchLogin(vm.reauthorizeUrl(), signedOut = false) },
                    )
                    SettingsPage.Beta -> BetaPage(settings, vm)
                    SettingsPage.Support -> SupportPage(vm)
                    SettingsPage.About -> AboutPage(settings, vm) { subPage = it }
                    SettingsPage.Developer -> DeveloperPage(vm) { subPage = it }
                }
            }
          }
        }
        }
    }
    }
}

/** Shared between the search field on the home and the bar of the search page. */
private const val SEARCH_BAR = "settings-search-bar"

/**
 * Search over all settings: a field in the title bar and the matches below, each with its category.
 * A result opens its category at the setting. [modifier] goes on the search bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchPage(modifier: Modifier, colorful: Boolean, query: String, onQuery: (String) -> Unit, onOpen: (SearchEntry) -> Unit, onBack: () -> Unit) {
    val resources = LocalResources.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val results = remember(query, resources) {
        fun text(res: Int) = SettingsSearch.plainTitle(resources.getString(res))
        val matching = SEARCH_INDEX.filter { e ->
            SettingsSearch.matches(query, (listOfNotNull(e.title, e.hint, e.page.title, e.place.group) + e.also).map(::text))
        }
        // Pages first, as the place to look around; then titles matching the query, then entries
        // that only mention it.
        val (pages, settings) = matching.partition { it.key == null }
        val (named, mentioned) = settings.partition { SettingsSearch.matches(query, listOf(text(it.title))) }
        // The subtitle says why a result matched: a page's summary, a setting's page and group, and
        // for a setting found by another word, that word too.
        fun why(e: SearchEntry): String {
            if (e.key == null) {
                val word = e.also.map(::text).firstOrNull { SettingsSearch.matches(query, listOf(it)) }
                return listOfNotNull(text(e.page.summary), word).joinToString(" · ")
            }
            val place = listOfNotNull(e.page.title, e.place.group).joinToString(" › ") { text(it) }
            if (SettingsSearch.matches(query, listOf(text(e.title), place))) return place
            val reason = (listOfNotNull(e.hint) + e.also).map(::text).firstOrNull { SettingsSearch.matches(query, listOf(it)) }
            return if (reason == null) place else "$place · $reason"
        }
        (pages + named + mentioned).map { SearchResult(it, text(it.title), why(it)) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        // With the keyboard, so the last results can still be scrolled up.
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            // The same pill as the field on the home, moved to the top, so opening the search
            // reads as that field growing rather than a new page.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .then(modifier)
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    TextField(
                        value = query,
                        onValueChange = onQuery,
                        placeholder = { Text(stringResource(R.string.settings_search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Default.Close, stringResource(R.string.settings_search_clear))
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (query.isNotBlank() && results.isEmpty()) {
                Text(
                    stringResource(R.string.settings_search_none),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
            if (results.isNotEmpty()) SettingsGroup {
                results.forEach { (entry, title, subtitle) ->
                    item {
                        ListItem(
                            headlineContent = { Text(highlighted(title, query)) },
                            supportingContent = { Text(highlighted(subtitle, query), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { CategoryIcon(entry.page.icon(), entry.page.hue.takeIf { colorful }) },
                            colors = transparentItem(),
                            modifier = Modifier.tileClickable { onOpen(entry) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** [text] with the words of [query] in bold, to show why a result matched. */
@Composable
private fun highlighted(text: String, query: String): AnnotatedString {
    val bold = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    return buildAnnotatedString {
        append(text)
        query.split(' ').filter { it.isNotBlank() }.forEach { word ->
            var from = text.indexOf(word, ignoreCase = true)
            while (from >= 0) {
                addStyle(bold, from, from + word.length)
                from = text.indexOf(word, from + word.length, ignoreCase = true)
            }
        }
    }
}

/** One settings page with a collapsing large title bar and scrolling content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScaffold(
    title: Int?,
    onBack: () -> Unit,
    onSearch: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    snackbar: SnackbarHostState? = null,
    enterInOrder: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val back = @Composable {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
    }
    Scaffold(
        // Only the large bar collapses. On a page without one (about) the connection would swallow
        // every scroll.
        modifier = if (title != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        // With the keyboard, so a page's text field (the badge search) is not covered by it.
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { snackbar?.let { MessagePillHost(it) } },
        topBar = {
            // Without a heading the large bar would be empty space, so a plain bar is used.
            if (title == null) {
                TopAppBar(title = {}, navigationIcon = back)
            } else {
                LargeTopAppBar(
                    title = { Text(stringResource(title)) },
                    navigationIcon = back,
                    actions = {
                        if (onSearch != null) {
                            AnimatedVisibility(scrollBehavior.state.collapsedFraction > 0.9f, enter = fadeIn(), exit = fadeOut()) {
                                IconButton(onClick = onSearch) { Icon(Icons.Default.Search, stringResource(R.string.settings_search)) }
                            }
                        }
                        actions()
                    },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            CompositionLocalProvider(LocalPageEntrance provides remember { PageEntrance(enterInOrder) }) { content() }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Opens the search; a field rather than an icon, so it is the first thing seen on the home. */
@Composable
private fun SearchField(modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().height(56.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
            Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Text(
                stringResource(R.string.settings_search),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The categories, in their sections. */
@Composable
private fun Home(settings: Settings, newCategories: Set<SettingsPage>, open: (SettingsPage) -> Unit) {
    val colorful = settings.colorfulCategories
    val pages = SettingsPage.entries.filter { it.shown(settings) }
    SettingsSection.entries.forEach { section ->
        SettingsGroup(section.title) {
            pages.filter { it.section == section }.forEach { p ->
                item {
                    ListItem(
                        headlineContent = {
                            val name = stringResource(p.title)
                            if (p in newCategories) BadgedTitle(name, FontWeight.Medium) { NewBadge() }
                            else Text(name, fontWeight = FontWeight.Medium)
                        },
                        supportingContent = { Text(stringResource(p.summary)) },
                        leadingContent = { CategoryIcon(p.icon(), p.hue.takeIf { colorful }) },
                        colors = transparentItem(),
                        modifier = Modifier.tileClickable { open(p) },
                    )
                }
            }
        }
    }
}
