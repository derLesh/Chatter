package me.lesh.chatter.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.SettingsPage
import me.lesh.chatter.ui.SettingsPageIcon
import me.lesh.chatter.ui.SettingsSubPage
import me.lesh.chatter.ui.chat.BuildStripe
import me.lesh.chatter.ui.chat.botName
import me.lesh.chatter.ui.chat.siteName

/** Where a setting is: its page and, if it has one, the heading it is under or the sub-page it is on. */
internal data class SearchPlace(val page: SettingsPage, val group: Int? = null, val subPage: SettingsSubPage? = null)

/**
 * One searchable setting: its title, its place, and other terms it may be found by. [key] is the
 * tile or group it opens at; null for a page itself.
 */
internal class SearchEntry(
    val title: Int,
    val place: SearchPlace,
    val hint: Int? = null,
    val also: List<Int> = emptyList(),
    val key: Int? = title,
    val shownWhen: ShownWhen? = null,
) {
    val page: SettingsPage get() = place.page

    /** If the result is hidden, open the switch that makes it available. */
    fun openAt(settings: Settings, dark: Boolean): SearchTarget {
        val prerequisite = shownWhen?.firstUnmet(settings, dark)
        return SearchTarget(prerequisite?.key ?: key, if (prerequisite?.onParent == true) null else place.subPage)
    }
}

internal data class SearchTarget(val key: Int?, val subPage: SettingsSubPage?)

/**
 * A setting that only shows while the setting at [key] is as [met] says; [met] also gets whether
 * the app is dark. While it is hidden, the search opens at that setting instead.
 */
internal class ShownWhen(
    val key: Int,
    val onParent: Boolean = false,
    private val requires: ShownWhen? = null,
    private val met: (Settings, Boolean) -> Boolean,
) {
    /** A prerequisite can itself be hidden, as with full screen when the in-app browser is off. */
    fun firstUnmet(settings: Settings, dark: Boolean): ShownWhen? =
        requires?.firstUnmet(settings, dark) ?: takeUnless { met(settings, dark) }
}

private val unlessReadOnly = ShownWhen(R.string.settings_read_only, onParent = true) { s, _ -> !s.readOnly }

/** What [site]'s own page has besides its switch; the 7TV page has nothing more. */
private fun postPartTerms(site: PostSite): List<Int> {
    if (site == PostSite.SevenTv) return emptyList()
    val names = PostPartNames(site)
    return listOf(
        R.string.settings_post_compact,
        names.avatar,
        R.string.settings_post_date,
        names.text,
        names.media,
        R.string.settings_post_picture_size,
        names.counts,
    )
}

/**
 * Everything the search finds, in page order. A setting is found by its tile key
 * (`item(R.string.x)`), so a new searchable setting needs the key on its tile and a line here.
 */
internal val SEARCH_INDEX: List<SearchEntry> by lazy {
    buildList {
        // Keep familiar names searchable even when a group has moved.
        val channelActions = listOf(R.string.add_channel, R.string.rename_channel, R.string.combine_channels)
        SettingsPage.entries.filter { it.inThisBuild }.forEach { page ->
            val also = when (page) {
                SettingsPage.Channels -> channelActions
                SettingsPage.Media -> listOf(R.string.search_also_media)
                SettingsPage.Posts -> listOf(R.string.settings_previews_note)
                SettingsPage.Account -> listOf(R.string.login_button)
                else -> emptyList()
            }
            add(SearchEntry(page.title, SearchPlace(page), page.summary, also, key = null))
        }
        val colors = SearchPlace(SettingsPage.Appearance, R.string.settings_group_colors)
        add(SearchEntry(R.string.settings_theme, colors, also = THEME_MODES.map { it.second } + R.string.search_also_theme))
        add(SearchEntry(R.string.settings_dynamic_color, colors, R.string.settings_dynamic_color_hint, also = listOf(R.string.search_also_dynamic_color)))
        add(SearchEntry(R.string.settings_pure_black, colors, R.string.settings_pure_black_hint, shownWhen = ShownWhen(R.string.settings_theme) { _, dark -> dark }))
        add(SearchEntry(R.string.settings_app_icon, colors.copy(subPage = SettingsSubPage.AppIcons), also = APP_ICON_TERMS))
        val chatText = SearchPlace(SettingsPage.Appearance, R.string.settings_group_text)
        add(SearchEntry(R.string.settings_font_size, chatText, also = listOf(R.string.search_also_font_size)))
        add(SearchEntry(R.string.settings_line_spacing, chatText, also = LINE_SPACINGS.map { it.second }))
        add(SearchEntry(R.string.settings_message_dividers, chatText))
        add(SearchEntry(R.string.settings_alternate_background, chatText, R.string.settings_alternate_background_hint))
        val names = SearchPlace(SettingsPage.Appearance, R.string.settings_group_names)
        add(SearchEntry(R.string.settings_name_colors, names, R.string.settings_name_colors_hint))
        add(SearchEntry(R.string.settings_name_style, names, also = NAME_STYLES.map { it.second }))
        add(SearchEntry(R.string.settings_timestamps, names, also = listOf(R.string.search_also_time)))
        val screen = SearchPlace(SettingsPage.Appearance, R.string.settings_group_screen)
        add(SearchEntry(R.string.settings_keep_screen_on, screen, R.string.settings_keep_screen_on_hint, also = listOf(R.string.search_also_screen)))
        add(SearchEntry(R.string.settings_keep_screen_on_when_quiet, screen, R.string.settings_keep_screen_on_when_quiet_hint, shownWhen = ShownWhen(R.string.settings_keep_screen_on) { s, _ -> s.keepScreenOn }))
        add(SearchEntry(R.string.settings_dim_until_touched, screen, R.string.settings_dim_until_touched_hint, also = listOf(R.string.search_also_dim), shownWhen = ShownWhen(R.string.settings_keep_screen_on) { s, _ -> s.keepScreenOn }))
        val inChat = SearchPlace(SettingsPage.Messages, R.string.settings_group_in_chat)
        add(SearchEntry(R.string.settings_smooth_scrolling, inChat, R.string.settings_smooth_scrolling_hint))
        add(SearchEntry(R.string.settings_deleted_messages, inChat, also = DELETED_MESSAGES.map { it.second }))
        add(
            SearchEntry(
                R.string.settings_show_deleted_where_mod,
                inChat,
                R.string.settings_show_deleted_where_mod_hint,
                also = listOf(R.string.settings_deleted_messages),
                shownWhen = ShownWhen(R.string.settings_deleted_messages) { s, _ -> s.deletedMessages == DeletedMessages.Hidden },
            ),
        )
        add(SearchEntry(R.string.settings_special_messages, inChat.copy(subPage = SettingsSubPage.SpecialMessages), also = SPECIAL_MESSAGE_TITLES.map { it.second }))
        add(SearchEntry(R.string.settings_gifts_in_one_line, inChat, R.string.settings_gifts_in_one_line_hint))
        add(SearchEntry(R.string.settings_whispers_in_chat, inChat))
        add(SearchEntry(R.string.settings_missed_mentions_button, inChat, R.string.settings_missed_mentions_button_hint))
        val history = SearchPlace(SettingsPage.Messages, R.string.settings_group_history)
        add(SearchEntry(R.string.settings_message_limit, history))
        add(SearchEntry(R.string.settings_load_history, history, R.string.settings_load_history_hint))
        val controls = SearchPlace(SettingsPage.Messages, R.string.settings_group_controls)
        add(SearchEntry(R.string.settings_message_tap, controls))
        add(SearchEntry(R.string.settings_name_tap, controls))
        add(SearchEntry(R.string.settings_swipe_to_reply, controls, R.string.settings_swipe_to_reply_hint))
        add(SearchEntry(R.string.settings_haptics, controls, R.string.settings_haptics_hint))
        val userCard = SearchPlace(SettingsPage.Messages, R.string.settings_group_user_card)
        add(SearchEntry(R.string.settings_user_card_buttons_first, userCard, R.string.settings_user_card_buttons_first_hint))
        add(SearchEntry(R.string.settings_copy_first, userCard))
        add(SearchEntry(R.string.settings_user_card_attachments, userCard, R.string.settings_user_card_attachments_hint))
        val typing = SearchPlace(SettingsPage.Typing)
        add(SearchEntry(R.string.settings_read_only, typing, R.string.settings_read_only_hint))
        val suggestions = SearchPlace(SettingsPage.Typing, R.string.settings_group_suggestions)
        add(SearchEntry(R.string.settings_emote_suggestions, suggestions, R.string.settings_emote_suggestions_hint, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_typed_emote_names, suggestions, R.string.settings_typed_emote_names_hint, also = listOf(R.string.search_also_typed_emote_names), shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_user_suggestions, suggestions, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_bot_commands, suggestions.copy(subPage = SettingsSubPage.BotCommands), R.string.settings_bot_commands_hint, also = Bot.entries.map(::botName), shownWhen = unlessReadOnly))
        add(
            SearchEntry(
                R.string.settings_mention_with_at,
                suggestions,
                shownWhen = ShownWhen(R.string.settings_user_suggestions, requires = unlessReadOnly) { s, _ -> s.userSuggestions },
            ),
        )
        add(
            SearchEntry(
                R.string.settings_forgive_typos,
                suggestions,
                R.string.settings_forgive_typos_hint,
                also = listOf(R.string.search_also_forgive_typos),
                shownWhen = ShownWhen(R.string.settings_emote_suggestions, requires = unlessReadOnly) { s, _ -> s.emoteSuggestions || s.userSuggestions },
            ),
        )
        val input = SearchPlace(SettingsPage.Typing, R.string.settings_group_input)
        add(SearchEntry(R.string.settings_always_count_characters, input, R.string.settings_always_count_characters_hint, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_chat_above_reply, input, R.string.settings_chat_above_reply_hint, shownWhen = unlessReadOnly))
        if (BuildStripe.offered) add(SearchEntry(R.string.settings_build_stripe, input, R.string.settings_build_stripe_hint, shownWhen = unlessReadOnly))
        val sending = SearchPlace(SettingsPage.Typing, R.string.settings_group_sending)
        add(SearchEntry(R.string.settings_send_repeats, sending, R.string.settings_send_repeats_hint))
        add(SearchEntry(R.string.settings_newest_after_sending, sending, R.string.settings_newest_after_sending_hint, shownWhen = unlessReadOnly))
        val emotes = SearchPlace(SettingsPage.Emotes, R.string.settings_group_emotes)
        add(SearchEntry(R.string.settings_emotes_enabled, emotes, R.string.settings_emotes_new_messages_hint))
        add(SearchEntry(R.string.settings_emote_size, emotes))
        add(SearchEntry(R.string.settings_animated_emotes, emotes))
        add(SearchEntry(R.string.settings_slow_idle_emotes, emotes, R.string.settings_slow_idle_emotes_hint, shownWhen = ShownWhen(R.string.settings_animated_emotes) { s, _ -> s.animatedEmotes }))
        add(SearchEntry(R.string.settings_zero_width, emotes, R.string.settings_zero_width_hint))
        add(SearchEntry(R.string.settings_hidden_emotes, emotes.copy(subPage = SettingsSubPage.HiddenEmotes), R.string.settings_hidden_emotes_hint))
        add(SearchEntry(R.string.settings_providers, SearchPlace(SettingsPage.Emotes), also = Provider.entries.map { it.title }))
        val providers = SearchPlace(SettingsPage.Emotes, R.string.settings_providers)
        Provider.entries.forEach {
            add(SearchEntry(it.title, SearchPlace(SettingsPage.Emotes, R.string.settings_providers, providerPage(it))))
        }
        add(SearchEntry(R.string.settings_provider_global_emotes, providers, R.string.settings_provider_global_emotes_hint, key = R.string.settings_providers))
        fun onPageOf(provider: Provider) = SearchPlace(SettingsPage.Emotes, provider.title, providerPage(provider))
        val twitch = onPageOf(Provider.Twitch)
        add(
            SearchEntry(
                R.string.settings_badge_kinds,
                twitch,
                shownWhen = ShownWhen(R.string.settings_provider_badges) { s, _ -> BadgeProvider.Twitch in s.badgeProviders },
            ),
        )
        val ffz = onPageOf(Provider.Ffz)
        add(
            SearchEntry(
                R.string.settings_ffz_channel_badges,
                ffz,
                R.string.settings_ffz_channel_badges_hint,
                shownWhen = ShownWhen(R.string.settings_provider_badges) { s, _ -> BadgeProvider.Ffz in s.badgeProviders },
            ),
        )
        add(
            SearchEntry(
                R.string.settings_ffz_effects,
                ffz,
                R.string.settings_ffz_effects_hint,
                shownWhen = ShownWhen(R.string.settings_provider_emotes) { s, _ -> EmoteProvider.Ffz in s.emoteProviders },
            ),
        )
        val sevenTv = onPageOf(Provider.SevenTv)
        add(SearchEntry(R.string.seventv_login_title, sevenTv, R.string.settings_seventv_login_hint, also = listOf(R.string.settings_seventv_logout)))
        val badgesOn = ShownWhen(R.string.settings_provider_badges) { s, _ -> BadgeProvider.SevenTv in s.badgeProviders }
        val anyEmotes = ShownWhen(R.string.settings_emotes_enabled, onParent = true) { s, _ -> s.emotesEnabled }
        val emotesOn = ShownWhen(R.string.settings_provider_emotes, requires = anyEmotes) { s, _ -> EmoteProvider.SevenTv in s.emoteProviders }
        add(SearchEntry(R.string.settings_unlisted_7tv, sevenTv, shownWhen = emotesOn))
        add(SearchEntry(R.string.settings_seventv_events, sevenTv, R.string.settings_seventv_events_hint, shownWhen = emotesOn))
        add(SearchEntry(R.string.settings_seventv_paints, sevenTv, R.string.settings_seventv_paints_hint, shownWhen = badgesOn))
        add(SearchEntry(R.string.settings_seventv_own_style, sevenTv, R.string.settings_seventv_own_style_hint, shownWhen = badgesOn))
        val words = SearchPlace(SettingsPage.Filters, R.string.settings_group_words)
        add(SearchEntry(R.string.settings_keywords, words.copy(subPage = SettingsSubPage.MentionKeywords), R.string.settings_keywords_summary, also = listOf(R.string.search_also_highlight)))
        add(SearchEntry(R.string.settings_mute_keywords, words.copy(subPage = SettingsSubPage.MuteKeywords), R.string.settings_mute_keywords_summary, also = listOf(R.string.search_also_mute_keywords)))
        val filters = SearchPlace(SettingsPage.Filters, R.string.settings_group_filters)
        add(SearchEntry(R.string.settings_rules, filters.copy(subPage = SettingsSubPage.Rules), R.string.settings_rules_summary, also = listOf(R.string.rule_regex, R.string.rule_target_role, R.string.rule_action_dont_notify, R.string.search_also_rules)))
        add(SearchEntry(R.string.settings_blocked_users, filters.copy(subPage = SettingsSubPage.BlockedUsers), also = listOf(R.string.search_also_block)))
        add(SearchEntry(R.string.settings_highlight_color, SearchPlace(SettingsPage.Filters, R.string.settings_group_mentions), R.string.settings_highlight_color_hint, also = listOf(R.string.search_also_highlight_color)))
        val mentions = SearchPlace(SettingsPage.Notifications, R.string.settings_group_mentions)
        add(SearchEntry(R.string.settings_mention_channels, mentions.copy(subPage = SettingsSubPage.MentionChannels), R.string.settings_mention_channels_hint, also = listOf(R.string.channel_notification_settings)))
        add(SearchEntry(R.string.settings_read_elsewhere, mentions, R.string.settings_read_elsewhere_hint, also = listOf(R.string.search_also_read_elsewhere)))
        add(SearchEntry(R.string.settings_sender_avatars, mentions, R.string.settings_sender_avatars_hint))
        add(SearchEntry(R.string.settings_bubbles, mentions, R.string.settings_bubbles_hint))
        val live = SearchPlace(SettingsPage.Notifications, R.string.settings_group_live)
        add(SearchEntry(R.string.settings_live_notifications, live, R.string.settings_live_notifications_hint))
        add(SearchEntry(R.string.settings_live_channels, live.copy(subPage = SettingsSubPage.LiveChannels), R.string.settings_live_channels_summary, shownWhen = ShownWhen(R.string.settings_live_notifications, onParent = true) { s, _ -> s.liveNotifications }))
        val background = SearchPlace(SettingsPage.Notifications, R.string.settings_group_background)
        add(SearchEntry(R.string.settings_close_with_app, background, R.string.settings_close_with_app_hint))
        add(SearchEntry(R.string.settings_system_notifications, background, R.string.settings_notifications_hint))
        val switching = SearchPlace(SettingsPage.Channels, R.string.settings_group_switching_channels)
        add(SearchEntry(R.string.settings_channel_tabs, switching, R.string.settings_channel_tabs_hint))
        add(SearchEntry(R.string.settings_unread_title_bar, switching, R.string.settings_unread_title_bar_hint))
        add(SearchEntry(R.string.settings_carousel, switching, R.string.settings_carousel_hint))
        add(SearchEntry(R.string.settings_channel_order, switching, also = CHANNEL_ORDERS.map { it.second } + R.string.search_also_channel_order))
        val media = SearchPlace(SettingsPage.Media, R.string.settings_group_show_pictures)
        add(SearchEntry(R.string.settings_inline_images, media, R.string.settings_media_note))
        add(SearchEntry(R.string.settings_image_hosts, media.copy(subPage = SettingsSubPage.ImageHosts)))
        add(SearchEntry(R.string.settings_show_gifs, media, R.string.settings_show_gifs_hint, also = listOf(R.string.settings_media_note)))
        add(SearchEntry(R.string.settings_group_send_pictures, SearchPlace(SettingsPage.Media)))
        val sendPictures = SearchPlace(SettingsPage.Media, R.string.settings_group_send_pictures)
        add(SearchEntry(R.string.settings_uploader, sendPictures.copy(subPage = SettingsSubPage.ImageUploader), R.string.settings_uploader_hint, also = listOf(R.string.uploader_add, R.string.uploader_info_key)))
        add(SearchEntry(R.string.settings_recent_uploads, sendPictures.copy(subPage = SettingsSubPage.RecentUploads), also = listOf(R.string.uploads_keep)))
        add(SearchEntry(R.string.settings_remove_picture_info, sendPictures, R.string.settings_remove_picture_info_hint, also = listOf(R.string.search_also_exif)))
        add(SearchEntry(R.string.settings_shrink_pictures, sendPictures, R.string.settings_shrink_pictures_hint, also = listOf(R.string.search_also_shrink)))
        PostSite.entries.forEach { site ->
            add(SearchEntry(siteName(site), SearchPlace(SettingsPage.Posts, subPage = postSitePage(site)), also = postPartTerms(site)))
        }
        add(SearchEntry(R.string.settings_blur_nsfw_posts, SearchPlace(SettingsPage.Posts, R.string.settings_group_post_all), R.string.settings_blur_nsfw_posts_hint))
        val browser = SearchPlace(SettingsPage.Browser, R.string.settings_group_open_links)
        val inApp = ShownWhen(R.string.settings_links_in_app) { s, _ -> s.linksInApp }
        val partialScreen = ShownWhen(R.string.settings_links_full_screen, requires = inApp) { s, _ -> !s.linksFullScreen }
        add(SearchEntry(R.string.settings_links_in_app, browser, R.string.settings_links_in_app_hint, also = listOf(R.string.search_also_custom_tabs)))
        add(SearchEntry(R.string.settings_links_full_screen, browser, R.string.settings_links_full_screen_hint, shownWhen = inApp))
        add(SearchEntry(R.string.settings_chat_above_links, browser, R.string.settings_chat_above_links_hint, shownWhen = partialScreen))
        add(SearchEntry(R.string.settings_posts_in_their_app, browser, R.string.settings_posts_in_their_app_hint, shownWhen = inApp))
        add(SearchEntry(R.string.settings_full_links, SearchPlace(SettingsPage.Browser, R.string.settings_group_link_text), R.string.settings_full_links_hint))
        val linkText = SearchPlace(SettingsPage.Browser, R.string.settings_group_link_text)
        add(SearchEntry(R.string.settings_site_icons, linkText, R.string.settings_site_icons_hint, also = listOf(R.string.search_also_favicon)))
        add(
            SearchEntry(
                R.string.settings_site_icon_sources,
                linkText,
                R.string.settings_site_icon_sources_hint,
                also = listOf(R.string.search_also_favicon, R.string.settings_site_icons_duckduckgo, R.string.settings_site_icons_google),
                shownWhen = ShownWhen(R.string.settings_site_icons) { s, _ -> s.siteIcons },
            ),
        )
        add(SearchEntry(R.string.settings_stats_reset, SearchPlace(SettingsPage.Stats), R.string.settings_stats_reset_hint))
        val storage = SearchPlace(SettingsPage.Storage)
        add(SearchEntry(R.string.storage_group, storage, also = listOf(R.string.storage_images, R.string.storage_emote_lists)))
        add(SearchEntry(R.string.storage_clear_cache, SearchPlace(SettingsPage.Storage, R.string.storage_group), R.string.storage_clear_cache_hint))
        add(SearchEntry(R.string.settings_stats_group_data, storage, also = listOf(R.string.settings_stats_data_background)))
        add(SearchEntry(R.string.settings_mobile_data, storage.copy(group = R.string.settings_group_mobile_data), R.string.settings_mobile_data_hint, also = MOBILE_DATA.map { it.second } + R.string.search_also_data))
        val backup = SearchPlace(SettingsPage.Backup)
        add(SearchEntry(R.string.backup_last, backup))
        add(SearchEntry(R.string.backup_export, backup, R.string.backup_export_hint))
        add(SearchEntry(R.string.backup_import, backup, R.string.backup_import_hint))
        val account = SearchPlace(SettingsPage.Account)
        add(SearchEntry(R.string.settings_group_accounts, account, also = listOf(R.string.add)))
        add(SearchEntry(R.string.logout, account))
        val labs = SearchPlace(SettingsPage.Beta)
        add(SearchEntry(R.string.settings_catch_up, labs, R.string.settings_catch_up_hint))
        add(SearchEntry(R.string.settings_colorful_categories, labs, R.string.settings_colorful_categories_hint))
        if (BuildConfig.ASSISTANT_ACCESS) add(SearchEntry(R.string.settings_assistant, labs, R.string.settings_assistant_hint))
        val about = SearchPlace(SettingsPage.About)
        add(SearchEntry(R.string.settings_changelog, about.copy(subPage = SettingsSubPage.Changelog), R.string.settings_changelog_summary))
        add(SearchEntry(R.string.settings_source_code, about, R.string.settings_source_code_summary))
        val problems = SearchPlace(SettingsPage.About, R.string.settings_problems)
        add(SearchEntry(R.string.settings_report_issue, problems, R.string.settings_report_issue_summary))
        add(SearchEntry(R.string.crashes_title, problems.copy(subPage = SettingsSubPage.Crashes)))
        add(SearchEntry(R.string.debug_log, problems.copy(subPage = SettingsSubPage.Log)))
        add(SearchEntry(R.string.settings_security, about, R.string.settings_security_summary))
        add(SearchEntry(R.string.settings_privacy, about, R.string.settings_privacy_summary))
        add(SearchEntry(R.string.settings_credits, about.copy(subPage = SettingsSubPage.Credits), R.string.settings_credits_summary))
        // Only the GitHub APK has this switch.
        if (BuildConfig.UPDATE_CHECK) add(SearchEntry(R.string.settings_update_check, about.copy(group = R.string.settings_group_updates), R.string.settings_update_check_hint))
        if (BuildConfig.DEBUG) {
            val developer = SearchPlace(SettingsPage.Developer)
            add(SearchEntry(R.string.settings_show_onboarding, developer, R.string.settings_show_onboarding_hint))
            add(SearchEntry(R.string.debug_stats, developer.copy(subPage = SettingsSubPage.DebugStats), R.string.debug_stats_hint))
            add(SearchEntry(R.string.settings_show_recap, developer, R.string.settings_show_recap_hint))
        }
    }
}

internal data class SearchResult(val entry: SearchEntry, val title: String, val subtitle: String)

/** The texts of the settings in one language. Normalizing them all is slow, so each is done once, not for every letter typed. */
internal class SearchTexts(private val string: (Int) -> String) {
    private val plain = HashMap<Int, String>()
    private val normalized = HashMap<Int, String>()

    fun plain(res: Int): String = plain.getOrPut(res) { string(res) }

    fun normalized(res: Int): String = normalized.getOrPut(res) { SettingsSearch.normalize(plain(res)) }
}

/**
 * An exact title goes straight to the top, even when a page summary mentions the same word.
 * Within each tier keep the order of [index], where categories precede their settings.
 */
internal fun searchSettings(query: String, texts: SearchTexts, index: List<SearchEntry> = SEARCH_INDEX): List<SearchResult> {
    val words = SettingsSearch.words(query)
    fun matches(res: List<Int>) = SettingsSearch.matches(words, res.map(texts::normalized))
    val matching = index.filter { e ->
        matches(listOfNotNull(e.title, e.hint, e.page.section?.title, e.page.title, e.place.group) + e.also)
    }
    val normalized = SettingsSearch.normalize(query.trim())
    val (exact, others) = matching.partition { texts.normalized(it.title) == normalized }
    val (named, mentioned) = others.partition { matches(listOf(it.title)) }
    // The subtitle says why a result matched: a page's summary, a setting's page and group, and
    // for a setting found by another word, that word too.
    fun why(e: SearchEntry): String {
        if (e.key == null) {
            val word = e.also.firstOrNull { matches(listOf(it)) }
            val summary = listOfNotNull(e.page.summary, word).joinToString(" · ", transform = texts::plain)
            return listOfNotNull(e.page.section?.title?.let(texts::plain), summary).joinToString(" › ")
        }
        val path = listOfNotNull(e.page.section?.title, e.page.title, e.place.group).distinct()
        val place = path.joinToString(" › ", transform = texts::plain)
        if (matches(path + e.title)) return place
        val reason = (listOfNotNull(e.hint) + e.also).firstOrNull { matches(listOf(it)) }
        return if (reason == null) place else "$place · ${texts.plain(reason)}"
    }
    return (exact + named + mentioned).map { SearchResult(it, texts.plain(it.title), why(it)) }
}

/**
 * Search over all settings: a field in the title bar and the matches below, each with its category.
 * A result opens its page or sub-page at the setting. [modifier] goes on the search bar.
 */
@Composable
internal fun SearchPage(modifier: Modifier, colorful: Boolean, query: String, onQuery: (String) -> Unit, onOpen: (SearchEntry) -> Unit, onBack: () -> Unit) {
    val resources = LocalResources.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val texts = remember(resources) { SearchTexts(resources::getString) }
    val results = remember(query, resources) {
        if (query.isBlank()) {
            listOf(
                R.string.settings_theme,
                R.string.settings_font_size,
                R.string.settings_mute_keywords,
                R.string.settings_blocked_users,
                R.string.storage_clear_cache,
            ).map { title ->
                val entry = SEARCH_INDEX.first { it.title == title }
                SearchResult(entry, texts.plain(title), texts.plain(entry.page.title))
            }
        } else searchSettings(query, texts)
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
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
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
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (results.isEmpty()) {
                Text(
                    stringResource(R.string.settings_search_none),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 40.dp),
                )
            } else {
                // A new list for each query: it starts at the top, and no row slides to a new place while typing.
                key(query) { SearchResults(results, colorful, query, onOpen) }
            }
        }
    }
}

@Composable
private fun SearchResults(results: List<SearchResult>, colorful: Boolean, query: String, onOpen: (SearchEntry) -> Unit) {
    SettingsLazyList {
        group(title = R.string.settings_suggestions.takeIf { query.isBlank() }) {
            tiles("result", results, key = { "${it.entry.title}" }) { (entry, title, subtitle) ->
                ListItem(
                    headlineContent = { Text(highlighted(title, query)) },
                    supportingContent = { Text(highlighted(subtitle, query), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { SettingsPageIcon(entry.page, colorful) },
                    colors = transparentItem(),
                    modifier = Modifier.tileClickable { onOpen(entry) },
                )
            }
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
